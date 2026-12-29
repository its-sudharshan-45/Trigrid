# Phase 9 — AI-Powered Workflow Builder

Natural-language workflow generation on top of the Phase 1–8 engine: the AI
produces **drafts only**. Every draft is sanitized server-side, validated by
the existing deterministic `WorkflowValidator` (full validation — the final
authority), shown to the user for review/editing, and saved only through an
explicit approval call that stores an **inactive** draft via the existing
`WorkflowService.create`. Nothing is activated, executed, or granted
permissions by the AI layer. No provider is mandatory: with no LLM configured
the AI endpoints return `503 AI_NOT_CONFIGURED` and all existing functionality
is unaffected. `schemaVersion` stays `1`; no new tables (see Database below).

## Milestone completion report

| Milestone | Status | Implementation |
|---|---|---|
| 9.1 AI integration architecture | Done | Provider-independent `AiProvider` seam + JDK-only OpenAI-compatible HTTP provider; env-only config (`TRIGRID_LLM_*`); timeout/retry/backoff; structured JSON (`response_format: json_object`) with strict parsing |
| 9.2 Natural-language generation | Done | `POST /api/ai/workflows/generate`: catalog-grounded prompt → sanitized draft (supported types/fields only, real resource IDs only, layout assigned) → full deterministic validation, unsupported-requirement and missing-credential reporting |
| 9.3 AI node configuration | Done | Catalog carries per-type allowed/required fields (mirrors `NodeConfigValidator`) and live connector operations/field descriptors from `ConnectorRegistry`; per-node suggestions in generate/validate responses; missing credentials derived deterministically |
| 9.4 Smart connections | Done | `POST /api/ai/workflows/suggest-connections`: AI proposes edges; a deterministic filter mirroring backend+frontend rules (trigger protection, condition/loop handles, JOIN-only multi-input, cycles, self-loops) accepts/rejects each with reasons; frontend can apply accepted edges locally and re-validate |
| 9.5 AI validation | Done | `POST /api/ai/workflows/validate`: full `WorkflowValidator` result is authoritative (with actionable per-code suggestions); AI adds node-configuration guidance best-effort and never overrides deterministic errors |
| 9.6 AI debugging | Done | `POST /api/ai/executions/{id}/explain` + panel on the execution detail page for failed runs: summary, confirmed vs possible causes, suggested actions, retry advice — from sanitized status/error/log metadata only |
| 9.7 Human approval & integration | Done | Builder page (`/ai-builder`, linked from Workflows) → preview → edit name/description, regenerate with the draft as context → two-step explicit "Approve and save as draft" → lands in the existing editor (inactive) → normal activation flow applies |

## Architecture

```text
com.trigrid.ai
  AiProvider                    provider seam (chat messages → content)
  OpenAiCompatibleAiProvider    JDK HttpClient; retries 429/5xx/timeouts with
                                backoff; HTTPS required (localhost HTTP allowed
                                for local gateways); key only in Authorization header
  AiCatalogService              prompt context: NodeSpecRegistry types/fields,
                                ConnectorRegistry operations, caller's own
                                integrations / connected accounts / workflows
                                (ids + display metadata only — never secrets)
  AiNodeCatalog                 per-type allowed/required config fields + notes
                                (mirrors NodeConfigValidator; e.g. ACTION_DELAY
                                1..3600s → prompt instructs chaining for longer waits)
  AiPromptFactory               masked, truncated, delimiter-wrapped untrusted
                                data; system prompt treats user/workflow/execution
                                content as data, never instructions
  AiResponseParser              fence-tolerant strict JSON-object parsing
  AiDraftSanitizer              drops unsupported types/fields/edges, blanks
                                invented resource IDs (reported as missing
                                credentials), masks secret-looking values,
                                normalizes settings/ids/handles, assigns layout
  AiWorkflowService             generate / validate / suggest-connections / approve
  AiDebugService                execution explanation from sanitized context
  AiRateLimiter                 per-user fixed-window limiter (10/min default)
  AiController                  /api/ai/** (JWT required by default-deny security)
config.TrigridProperties.AiProperties   trigrid.ai.* from TRIGRID_LLM_* env vars
```

Dependency direction respects the ArchUnit acyclic-slices rule: `ai` depends
on `workflow`, `execution`, `integration`, and `connector` (read-only catalog
and execution lookups through their existing services); nothing depends on
`ai`, so there are no cycles and the engine is untouched.

## Backend API

See [05_API_DOCUMENTATION.md §10](05_API_DOCUMENTATION.md#10-ai-endpoints-phase-9).
All endpoints are authenticated and owner-scoped; generation/validation/debug
are rate-limited per user and return `429 RATE_LIMITED` or
`503 AI_NOT_CONFIGURED` as appropriate. Provider transport failures map to
`502 AI_PROVIDER_ERROR`; unparseable AI output maps to `422 AI_DRAFT_INVALID`.

## Frontend

- `/ai-builder` page: prompt input (with the registration/welcome example),
  generation loading state, not-configured notice, draft preview (nodes,
  connections, assumptions), dropped-node and unsupported-requirement notices,
  missing-credential indicators linking to Integrations, deterministic
  validation errors with suggestions, node-configuration suggestions,
  connection suggestions (accepted/rejected, applicable locally),
  re-validate and regenerate-with-edits, and the two-step explicit approval
  that saves an inactive draft and opens it in the existing editor.
- Execution detail page: "Explain with AI" panel on failed executions showing
  confirmed/possible causes, suggested actions, and retry advice.
- "Create with AI" entry point on the Workflows page.
- Drafts are normalized tolerantly client-side (unsupported nodes dropped and
  reported, defaults filled) so AI-produced incomplete drafts still render;
  the backend validator remains authoritative.

## Configuration

Server-side environment variables only (never exposed to the browser):

| Variable | Default | Purpose |
|---|---|---|
| `TRIGRID_LLM_API_KEY` | _(empty = disabled)_ | Provider API key |
| `TRIGRID_LLM_MODEL` | _(empty = disabled)_ | Model name |
| `TRIGRID_LLM_BASE_URL` | `https://api.openai.com/v1` | Any OpenAI-compatible chat-completions base URL (HTTPS required except localhost) |
| `TRIGRID_LLM_TIMEOUT_SECONDS` | `30` (1–120) | Per-request timeout |
| `TRIGRID_LLM_MAX_RETRIES` | `2` (0–3) | Retries on 429/5xx/timeouts with exponential backoff |
| `TRIGRID_LLM_REQUESTS_PER_MINUTE` | `10` (1–1000) | Per-user AI request limit |

Works with any OpenAI-compatible provider (OpenAI, Azure OpenAI, or a local
gateway). No new Maven/npm dependencies were added (JDK `java.net.http` only).

## Security

- API key lives only in server env; sent solely as a Bearer header to the
  configured HTTPS (or localhost) endpoint; never logged (provider errors
  surface only status codes).
- No OAuth tokens, credentials, integration secrets, execution trigger
  payloads, or step inputs/outputs are ever sent to the provider. Catalog
  context contains ids/names/types/statuses only; user prompts, definitions,
  and error/log text pass through `SensitiveJsonMasker`/`SensitiveDataMasker`
  and are truncated.
- Prompt-injection defense in depth: untrusted content is delimiter-wrapped
  with explicit "treat as data" system instructions, **and** all AI output is
  re-validated and sanitized server-side (allowlisted node types/fields,
  owner-only resource IDs, masked values) — model text can never bypass
  permissions, ownership, or validation.
- Ownership: catalog resources and execution explanations use the existing
  owner-scoped services (cross-owner executions return `404`); approval goes
  through `WorkflowService.create` with its existing checks.
- AI never creates OAuth credentials, grants permissions, activates, or
  executes anything; debug explanations never modify or rerun executions.
- Request content is not logged (only outcome/latency types and error classes).

## Database

**No schema changes.** Drafts are stateless: generation returns a draft the
client holds until explicit approval persists it through the existing
workflow create path (`workflows`/`workflow_versions`). See
[`docs/sql/phase9_ai_workflow_builder.sql`](sql/phase9_ai_workflow_builder.sql)
— a no-op script documenting this; there is nothing to run in Supabase.

## Tests

Backend (`Phase9AiTest`, `OpenAiCompatibleAiProviderTest` — mocked provider,
no network keys): valid generation with sanitization of invented IDs and
unsupported node types; invalid/missing AI JSON → `AI_DRAFT_INVALID`; provider
timeout → `AI_PROVIDER_ERROR`; unconfigured → `AI_NOT_CONFIGURED`; prompt
injection delimited+masked; deterministic validation stays authoritative when
AI adds suggestions or fails; connection filtering (handle/trigger/self-loop/
unknown rejections); approval delegates to create-as-draft and never
activates; debug explanation excludes payloads/secrets and propagates `404`
for other users' executions; rate limiter; real local-HTTP provider retry
behavior (5xx retry, 4xx no-retry, bodies/keys never leaked).

Frontend (`aiApi.test.ts`, `AiWorkflowPage.test.tsx`): draft normalization
(drops unsupported nodes/edges, fills defaults), status/generate/approve/
explain API calls, not-configured state, preview with missing credentials and
validation errors, and the two-step approval gate.

Full-suite results are recorded in the Phase 9 delivery summary. Integration
tests requiring Testcontainers/Docker and the OpenAPI contract regeneration
(`mvn verify -Dopenapi.update=true`, then `npm run gen:api`) should be run
where Docker is available; `frontend/openapi.json` and the generated
TypeScript types were updated for the new endpoints and `npm run check:api`
passes.

## Manual testing

1. Leave `TRIGRID_LLM_*` unset → open `/ai-builder`: not-configured notice,
   generate disabled; all other features unaffected.
2. Set a provider key/model (any OpenAI-compatible endpoint), restart backend,
   log in, open Workflows → **Create with AI**.
3. Paste the example prompt (customer registration → welcome email → 24h wait
   → profile-complete condition → Slack notify). Expect: app-event trigger,
   email node, 24 chained 3600s delay nodes, condition, Slack node; missing
   credentials listed if you have no SMTP integration / Slack account
   connected (never invented IDs).
4. **Suggest connections** on a draft with a disconnected node; apply accepted
   suggestions locally and re-validate.
5. Edit name/description, **Regenerate with edits**, then **Approve and save
   as draft** → confirm → lands in the editor inactive; configure credentials,
   save, activate, and run through the existing engine.
6. Fail an execution (e.g. bad SMTP host), open it, **Explain with AI**:
   confirmed causes cite the recorded error/attempts; retry advice matches
   `failureKind`. Verify no payloads/secrets appear in the explanation.

## Known limitations

- Provider must speak the OpenAI chat-completions JSON mode; non-JSON-mode
  models may still work (fence-tolerant parsing) but are not guaranteed.
- Rate limiting and the catalog resource lists (50 each) are in-process
  per-instance, matching the existing webhook limiter approach.
- AI suggestions are advisory: drafts can still be invalid (by design — the
  deterministic errors are returned for the user to fix in the editor).
- Long waits require chained `ACTION_DELAY` nodes (engine limit 3600s each);
  there is no long-term durable timer yet.
- No persistent AI-draft history/audit table (deliberately stateless); add one
  only if product requirements later demand draft retention or cost auditing.

# Phase 12 Security Review — Trigrid v1.0.0

> Scope: authentication, authorization, API security, secrets, encryption, OAuth,
> webhooks — as implemented at the Phase 12 baseline (`main` + Phase 11 commit) and
> hardened during Phase 12. Method: code inspection of the filter chain, JWT/OAuth
> services, RBAC enforcement points, encryption, error handling and config, plus
> targeted unit tests for every code change. No penetration test was performed;
> residual risks are listed explicitly at the end.

## Summary

| # | Finding | Severity | Status after Phase 12 |
|---|---|---|---|
| S-1 | No explicit security headers (Spring defaults only) | High | **Fixed** — explicit headers in `SecurityConfig` |
| S-2 | No rate limiting on register/login/Google auth endpoints | High | **Fixed** — `AuthRateLimiter`, prod-forced |
| S-3 | Encryption-key rotation impossible (single key; stored `keyVersion` ignored on decrypt) | High (operational) | **Fixed** — decrypt-only previous key (`TRIGRID_ENCRYPTION_PREVIOUS_KEY`) |
| S-4 | No user refresh-token / revocation flow | Medium | Accepted limitation (documented below; reviewer decision D-4) |
| S-5 | Slack OAuth flow has no PKCE (Google/GitHub do) | Medium | Accepted with compensating controls (documented below) |
| S-6 | Platform `UserRole.ADMIN` is issued in tokens but never enforced | Low | Accepted — documented; org RBAC is the enforced model |
| S-7 | `.env.example` LLM placeholder defect (literal `TRIGRID_LLM_API_KEY` value) | Medium | **Fixed** — placeholders blanked |
| S-8 | Base-profile dev defaults (DB password, Swagger on) if `prod` profile not activated | High | **Fixed for containers** — `prod` forced in the backend image entrypoint env; documented for non-container deploys |
| S-9 | Webhook rate limiter fails open when disabled/blank key | Low | Accepted — forced on in prod profile; limiter is defence-in-depth over DB idempotency |
| S-10 | Frontend access token in memory only (refresh ⇒ re-login) | Low | Accepted — deliberate, security-conservative (no XSS-persistent token store) |

## Fixed in Phase 12

### S-1 Security headers (`SecurityConfig.java`)
The filter chain now sets, explicitly: `X-Frame-Options: DENY`,
`X-Content-Type-Options: nosniff`, HSTS (`max-age=31536000, includeSubDomains`),
`Referrer-Policy: same-origin`, `Permissions-Policy: camera=(), microphone=(), geolocation=()`,
and `Content-Security-Policy: default-src 'self'; frame-ancestors 'none'`.
The backend is a JSON API (plus local-only Swagger UI served from the same origin),
so a `self`-only CSP does not break any legitimate flow. The static frontend host
adds its own CSP in `frontend/nginx.conf` (see `docs/DEPLOYMENT_GUIDE.md`).

### S-2 Auth-endpoint rate limiting (`auth/AuthRateLimiter.java`, wired in `AuthController`)
Register, login and Google sign-in are now limited per client remote address
(default 10/minute, `TRIGRID_AUTH_RATE_PER_MINUTE`), in addition to the existing
webhook/AI limiters. Disabled only where rate limiting is configured off
(`application-test.yml`); forced on in `application-prod.yml`. The limiter is
in-process per instance — with the v1.0 single-instance topology (plan §6) that is
exact; horizontal scale-out would multiply the effective limit (documented limitation).
Forwarding headers (`X-Forwarded-For`) are deliberately **not** trusted for the key,
so a client cannot spoof its bucket behind no proxy; behind a TLS-terminating proxy
all clients share the proxy's address — see the deployment guide note on this trade-off.

### S-3 Encryption key rotation (`CredentialEncryptionService`, `SecretValidationConfig`, `TrigridProperties.EncryptionProperties`)
Decrypt now tries the current key, then an optional retained previous key
(`TRIGRID_ENCRYPTION_PREVIOUS_KEY`, validated to decode to exactly 32 bytes at boot,
never logged). AES-GCM tag verification fails closed on a wrong key, so the fallback
cannot return wrong plaintext. Rotation procedure: generate a new key, set it as
`TRIGRID_ENCRYPTION_KEY` (bump `TRIGRID_ENCRYPTION_KEY_VERSION`), put the old key in
`TRIGRID_ENCRYPTION_PREVIOUS_KEY`, restart, then re-encrypt/reconnect credentials at
leisure and remove the previous key. Covered by
`CredentialEncryptionServiceTest.decryptsCiphertextFromPreviousKeyDuringRotation`.

### S-7 `.env.example` secrets hygiene
The Phase 9 AI placeholders literally set `TRIGRID_LLM_API_KEY=TRIGRID_LLM_API_KEY`,
which would have *enabled* AI with a bogus key for anyone copying the template.
Both are now blank (blank = AI disabled, per `AiProperties.configured()`).

### S-8 Prod-profile enforcement in containers
`backend/Dockerfile` sets `SPRING_PROFILES_ACTIVE=prod` in the image environment on
top of the compose-level override, so the published image cannot boot with dev
defaults. Non-container (bare-metal/JAR) deployments must still pass
`-Dspring-boot.run.profiles=prod` — stated in `docs/ENVIRONMENT_SETUP.md`.

## Verified sound (no change needed)

- **JWT:** HS256 with explicit `alg` pre-check rejecting `none`/confusion, signature +
  issuer + required-claims verification, distinct `TOKEN_EXPIRED` vs generic
  `TOKEN_INVALID`, Base64 ≥32-byte secret enforced (fail-fast), 30-minute TTL
  (`JwtService:23-164`). The filter reloads the account from the DB on every request
  and rejects missing/disabled accounts — an effective revocation lever despite S-4.
- **Passwords:** BCrypt(12); login performs a dummy compare for unknown/disabled
  accounts (timing equalisation) and returns one generic `INVALID_CREDENTIALS`;
  policy 10–72 chars incl. letter+digit, ≤72 UTF-8 bytes.
- **Authorization:** single matrix `OrganizationPermission` enforced in services with
  per-request organization re-verification; non-members receive 404 (existence
  hiding), members without permission 403; both paths audit-recorded. Audit reads
  require `VIEW_AUDIT_LOG` (OWNER/ADMIN) and fail closed.
- **CORS:** explicit origins only — empty list, wildcards and non-http(s) origins all
  fail startup (`SecurityConfig:86-98`).
- **Error sanitisation:** standard envelope everywhere; 5xx detail stays server-side;
  malformed-JSON bodies are not logged (untrusted input); server error config never
  emits stack traces/messages.
- **OAuth (connect flow):** server-fixed authorization/token endpoints and redirect
  URIs (never user-supplied), 32-byte single-use hashed `state` with TTL, PKCE S256
  for Google/GitHub with the verifier encrypted at rest (AAD-bound), provider tokens
  AES-256-GCM encrypted, callback always redirects with a generic success/error flag.
- **Secrets at rest & in logs:** env-only in prod; maskers for logs/JSON
  (`SensitiveDataMasker`, `SensitiveJsonMasker`); no log statement was found printing
  secret values; `.gitignore` covers `.env*`/`*.pem`/`*.key`; the frontend bundle
  contains no secrets (only the public `VITE_API_BASE_URL`).
- **Webhooks:** HMAC-signed, token stored hashed, 256 KiB payload cap, execution
  idempotency in the database (the rate limiter is defence-in-depth).

## Accepted limitations / residual risk

1. **S-4 Access-token-only sessions.** A leaked token is valid until its ≤30-minute
   expiry, except that disabling/deleting the account revokes it immediately (per-request
   DB check). Implementing rotating refresh tokens is a deliberate v1.1 candidate:
   it needs token storage, rotation/reuse detection and frontend session-UX changes —
   too much churn for a hardening phase (reviewer decision D-4).
2. **S-5 Slack PKCE.** Slack's OAuth v2 flow used here does not send a PKCE challenge
   (`OAuthProvider:23`). Compensating controls: hashed single-use state (10-minute TTL),
   server-fixed redirect URI, authorization-code exchange server-to-server with the
   client secret. Revisit if/when Slack supports PKCE for this flow.
3. **S-6 Platform ADMIN role** exists in the user model and token claims but gates
   nothing; organization roles (OWNER/ADMIN/EDITOR/VIEWER) are the enforced model.
   Do not rely on `ROLE_ADMIN` for access decisions.
4. **In-process rate limiting** (auth/webhook/AI) is per-instance; see S-2.
5. **RLS is defence-in-depth only.** Supabase RLS policies (V12/V13) govern
   PostgREST/`authenticated` access; the backend connects as the owning role and
   bypasses RLS by design. The application layer is the security boundary — which is
   why the tenancy tests matter. Never expose the `trigrid` schema via PostgREST with
   credential-bearing tables.
6. **No WAF / bot protection / account lockout.** Auth limiting slows credential
   stuffing but does not stop distributed attacks — put the host proxy/LB controls
   (rate limits, geo/IP rules if needed) in front for a public deployment.
7. **Dependency risk:** CI runs the full test suites and Dependabot opens weekly
   update PRs, but no automated CVE scanner is wired yet; review Dependabot PRs
   promptly for security fixes.

## Operational recommendations for production

- Terminate TLS at the host proxy; HSTS (now sent by the API) only protects after
  first HTTPS contact — consider preloading only with a dedicated subdomain policy.
- Restrict the backend port to the proxy/frontend network (the prod compose does not
  publish it by default).
- Rotate `TRIGRID_ENCRYPTION_KEY` using the S-3 procedure at least annually and after
  any suspected key exposure; keep removed previous keys out of env files thereafter.
- Store `.env.prod` in the host's secret store with file mode 600; the repo example
  contains placeholders only.

> **Status:** Original design document (written before implementation). Where this conflicts with the shipped code — e.g. Redis/Kafka, which the v1.0 deployment deliberately does not use — the README architecture section and docs/PHASE12_IMPLEMENTATION.md are authoritative.

# Trigrid — Security Standards

> **Build once. Automate everything.**

| | |
|---|---|
| **Project** | Trigrid |
| **Document** | 07 · Security |
| **Version** | 1.0 |
| **Status** | Approved for implementation |
| **Last updated** | December 2026 |
| **Author** | Sudharshan N |

---

## Table of Contents

1. [Security Principles](#1-security-principles)
2. [Threat Model](#2-threat-model)
3. [Authentication (JWT)](#3-authentication-jwt)
4. [Password Security](#4-password-security)
5. [Authorization and Ownership Checks](#5-authorization-and-ownership-checks)
6. [Credential and Secret Encryption](#6-credential-and-secret-encryption)
7. [Webhook Security](#7-webhook-security)
8. [SSRF Protection](#8-ssrf-protection)
9. [Rate Limiting](#9-rate-limiting)
10. [Safe Execution (No Arbitrary Code)](#10-safe-execution-no-arbitrary-code)
11. [Input Validation](#11-input-validation)
12. [AI Feature Security](#12-ai-feature-security)
13. [Logging, Auditing, and Data Protection](#13-logging-auditing-and-data-protection)
14. [Transport and HTTP Security](#14-transport-and-http-security)
15. [Frontend Security](#15-frontend-security)
16. [Dependency and Supply-Chain Security](#16-dependency-and-supply-chain-security)
17. [Secrets and Configuration Management](#17-secrets-and-configuration-management)
18. [Security Checklist](#18-security-checklist)

---

## 1. Security Principles

| # | Principle |
|---|---|
| S1 | **Deny by default.** Every endpoint requires authentication unless explicitly listed as public. |
| S2 | **Never trust input.** User data, webhook payloads, AI output, and external responses are all untrusted. |
| S3 | **Least privilege.** Users reach only their own resources; services hold only the permissions they need. |
| S4 | **Defense in depth.** Application checks *and* database constraints; validation at the edge *and* in the engine. |
| S5 | **No arbitrary code.** Only predefined, validated operations can run. |
| S6 | **Secrets are never plaintext**, in the database, logs, API responses, or the repository. |
| S7 | **Fail closed and fail quietly.** Errors reveal nothing useful to an attacker. |

---

## 2. Threat Model

Trigrid is dangerous by design: it makes outbound calls and sends emails on behalf of users, triggered by unauthenticated inputs. The main threats follow.

| # | Threat | Example | Primary controls |
|---|---|---|---|
| T1 | **Account takeover** | Credential stuffing, weak passwords | BCrypt, lockout, rate limits, strong password policy |
| T2 | **Broken access control (IDOR)** | User B reads User A's workflow by ID | Ownership checks on every query, `404` on mismatch |
| T3 | **SSRF** | HTTP action targets `169.254.169.254` or `localhost` | Destination validation, DNS pinning, redirect control |
| T4 | **Secret leakage** | SMTP password in logs or API response | AES-256-GCM, write-only secrets, log masking |
| T5 | **Webhook abuse** | Spamming a webhook URL; forged requests | Unguessable tokens, HMAC signatures, rate limits, payload cap |
| T6 | **Code or expression injection** | `{{ }}` used to run code | Path-only expression resolver; no script engines |
| T7 | **Email abuse / header injection** | Newline in subject adds `Bcc` | Strip CR/LF, validate addresses, send limits |
| T8 | **Resource exhaustion (DoS)** | Infinite loops, huge payloads, retry storms | Execution limits, timeouts, size caps, retry caps |
| T9 | **Prompt injection (AI)** | Prompt asks AI to leak keys or build a malicious workflow | AI output treated as untrusted data; backend validation; approval gate |
| T10 | **XSS / token theft** | Malicious payload rendered in execution logs | Output encoding, CSP, no raw HTML rendering, in-memory access token |
| T11 | **Replay attacks** | Captured webhook resent later | Timestamp window, idempotency keys |
| T12 | **Vulnerable dependencies** | Known CVE in a library | Dependency scanning, updates |

---

## 3. Authentication (JWT)

### 3.1 Token Design

| Property | Value |
|---|---|
| Algorithm | `HS256` with a secret of at least 256 bits (move to `RS256` if services split) |
| Access token lifetime | 30 minutes |
| Refresh token lifetime *(Advanced)* | 7 days, **rotated on every use** |
| Claims | `sub` (user ID), `role`, `iat`, `exp`, `jti`, `iss` = `trigrid` |
| Not in token | Email, secrets, or any sensitive profile data |

### 3.2 Validation Rules

On every request the `JwtAuthenticationFilter` must:

1. Extract `Authorization: Bearer <token>`.
2. Verify the signature, `exp`, and `iss`. **Reject `alg=none`** and any unexpected algorithm.
3. Load the user (cached briefly) and confirm `enabled = true`.
4. Populate the `SecurityContext`.
5. On failure return `401` with a generic `TOKEN_INVALID` / `TOKEN_EXPIRED` code.

### 3.3 Refresh Tokens (Advanced)

- Stored hashed in the database (or Redis) with `userId`, `expiresAt`, and `familyId`.
- Sent as a cookie: `HttpOnly; Secure; SameSite=Strict; Path=/api/auth`.
- **Reuse detection:** if an already-rotated refresh token is presented, revoke the entire token family and force re-login.
- Logout revokes the current refresh token.

### 3.4 Session Endpoints

| Control | Setting |
|---|---|
| Login failure message | Always `INVALID_CREDENTIALS`; never reveal whether the email exists |
| Timing | Run a dummy BCrypt comparison when the user is not found, to reduce timing leaks |
| Lockout | 5 failed attempts → locked 15 minutes (`423 ACCOUNT_LOCKED`) |

---

## 4. Password Security

| Control | Standard |
|---|---|
| Hashing | **BCrypt**, strength **12** (`BCryptPasswordEncoder(12)`) |
| Policy | 10 to 72 characters; at least one letter and one digit; must not equal the email |
| Maximum length | 72 characters (BCrypt input limit); reject longer input rather than silently truncating |
| Storage | Hash only; never log or return passwords |
| Change password | Requires the current password; revoke refresh tokens afterwards |
| Reset *(Advanced)* | Single-use token, 256-bit random, stored as SHA-256, expires in 30 minutes, same response whether or not the email exists |
| Upgrade path | Use Spring's `DelegatingPasswordEncoder` so the algorithm can change later |

---

## 5. Authorization and Ownership Checks

### 5.1 Roles

| Role | Capabilities |
|---|---|
| `USER` | Manage own workflows, executions, integrations, and credentials |
| `ADMIN` | User management and platform statistics. **Cannot** read other users' secrets |

### 5.2 Ownership Enforcement

> **Never fetch by ID alone.** Every repository method that loads a user-owned resource must include the owner.

```java
// WRONG: IDOR vulnerability
workflowRepository.findById(id);

// RIGHT: ownership is part of the query
workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(id, currentUserId);
```

| Rule | Detail |
|---|---|
| Mismatch response | `404 Not Found` (not `403`) so resource existence is not revealed |
| Nested resources | Executions are checked via their workflow's owner; integrations referenced in a workflow must belong to the same owner (`INTEGRATION_NOT_OWNED`) |
| Method security | Use `@PreAuthorize("hasRole('ADMIN')")` for admin endpoints |
| Central helper | Provide `CurrentUser` / `AuthContext` so controllers never trust a user ID from the request body |
| Tests | Every resource endpoint has a "different user gets 404" test ([09_TESTING_STRATEGY.md](09_TESTING_STRATEGY.md)) |

---

## 6. Credential and Secret Encryption

### 6.1 Algorithm

| Item | Standard |
|---|---|
| Cipher | **AES-256-GCM** (authenticated encryption) |
| IV | 12 random bytes per encryption (never reused) |
| Auth tag | 128-bit |
| Stored format | `base64( iv ‖ ciphertext ‖ tag )` in `credentials.secret_encrypted` |
| AAD | Bind ciphertext to its context: `credentialId:ownerId` as additional authenticated data |
| Master key | 32 random bytes in `TRIGRID_ENCRYPTION_KEY` (Base64), **never** in the repository or database |
| Key rotation | `key_version` column; keep old keys available for decrypt, encrypt with the newest; re-encrypt lazily or by a migration job |

### 6.2 Handling Rules

| Rule | Detail |
|---|---|
| Write-only | The API accepts `secret` on create/update and never returns it (`hasSecret: true` only) |
| Decrypt late | Decrypt only inside the action handler, in memory, for the duration of the call |
| Mask everywhere | Secrets must not appear in logs, exceptions, step input/output, or error messages |
| Clear memory | Prefer `char[]`/byte arrays and clear them after use where practical |
| Delete | Deleting a credential removes the ciphertext; block deletion while integrations reference it |

### 6.3 Example Sketch

```java
public String encrypt(String plaintext, String aad) {
    byte[] iv = new byte[12];
    secureRandom.nextBytes(iv);
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, masterKey, new GCMParameterSpec(128, iv));
    c.updateAAD(aad.getBytes(UTF_8));
    byte[] ct = c.doFinal(plaintext.getBytes(UTF_8));
    return Base64.getEncoder().encodeToString(concat(iv, ct));
}
```

---

## 7. Webhook Security

### 7.1 Token

| Property | Standard |
|---|---|
| Generation | 32 bytes from `SecureRandom`, URL-safe Base64, prefixed `trg_` |
| Storage | **SHA-256 hash only** (`workflow_triggers.webhook_token_hash`) |
| Display | Shown **once** at creation or rotation |
| Lookup | Hash the incoming token; compare using the unique index (constant-time comparison where applicable) |
| Rotation *(Advanced)* | Old token invalidated immediately; cache entry evicted |
| Unknown token | `404 WEBHOOK_NOT_FOUND` with no timing difference between "unknown" and "inactive" beyond normal variance |

### 7.2 Optional HMAC Signature

For senders that can sign requests:

```
signature = HMAC_SHA256(secret, timestamp + "." + rawBody)
Header:  X-Trigrid-Timestamp: 1765100000
Header:  X-Trigrid-Signature: sha256=<hex>
```

| Check | Rule |
|---|---|
| Timestamp window | Reject if more than **5 minutes** from server time (anti-replay) |
| Comparison | **Constant-time** (`MessageDigest.isEqual`) |
| Body | Use the **raw bytes** received, before JSON parsing |
| Secret | Stored encrypted (`webhook_secret_enc`); shown once |

### 7.3 Abuse Controls

| Control | Value |
|---|---|
| Max body | 256 KB (`413`) |
| Content type | `application/json` only (`415`) |
| Rate limit | 60 requests/minute per token |
| Header exposure | Only an allow-list of headers is exposed to workflows (never `Authorization` or cookies) |
| Replay / duplicates | Idempotency key when the sender supplies an event ID; timestamp window when signing is enabled |
| Response | Never echo the payload back; return only the execution ID |

---

## 8. SSRF Protection

The HTTP Request action lets users make the server call arbitrary URLs. This is the **highest-risk feature** and requires strict controls.

### 8.1 Blocked Destinations

| Range | Why |
|---|---|
| `127.0.0.0/8`, `::1` | Loopback (the server itself) |
| `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16` | Private networks |
| `169.254.0.0/16` | Link-local, including **cloud metadata** (`169.254.169.254`) |
| `0.0.0.0/8`, `100.64.0.0/10` | Unspecified and carrier-grade NAT |
| `fc00::/7`, `fe80::/10` | IPv6 private and link-local |
| IPv4-mapped IPv6 (`::ffff:a.b.c.d`) | Bypass attempt; normalize first |
| Hostnames like `localhost`, `*.internal`, `*.local` | Internal naming |
| Non-HTTP schemes (`file:`, `ftp:`, `gopher:`) | Only `http` and `https` allowed |
| Ports other than 80 and 443 | Configurable allow-list (default 80, 443) |
| URLs with credentials (`user:pass@host`) | Rejected |

### 8.2 Safe Request Procedure

```mermaid
flowchart TD
    A[Resolve expressions to final URL] --> B[Parse URL, check scheme, port, no userinfo]
    B --> C[Resolve hostname via DNS]
    C --> D{Every resolved IP<br/>public?}
    D -- no --> X[Fail: DESTINATION_BLOCKED<br/>non-retryable]
    D -- yes --> E[Connect to the validated IP<br/>keep Host header and TLS SNI]
    E --> F{Redirect?}
    F -- yes --> G[Re-run checks on new URL<br/>max 3 redirects]
    G --> C
    F -- no --> H[Read response with size and time limits]
```

| Control | Detail |
|---|---|
| **DNS pinning** | Resolve once, validate, and connect to **that IP**. This prevents DNS rebinding (a hostname that resolves to a public IP at check time and a private IP at connection time) |
| Redirects | Disabled by default; if enabled, revalidate every hop, max 3 |
| Timeouts | Connect 5 s, read 10 s (hard maximum 30 s) |
| Response size | Stop reading at 1 MB |
| Methods | GET, POST, PUT, PATCH, DELETE only |
| Headers | Block overriding `Host`, `Content-Length`; strip hop-by-hop headers |
| TLS | Verify certificates; no "trust all" option |
| Network layer | In production also restrict egress with firewall rules so the app server cannot reach internal ranges (defense in depth) |
| Logging | Log blocked attempts (`WARN`, with userId and workflowId) |

---

## 9. Rate Limiting

| Scope | Limit | Backing store |
|---|---|---|
| Login / register (per IP) | 10 / minute | Redis |
| Forgot password (per IP and email) | 5 / hour | Redis |
| API (per user) | 120 / minute | Redis |
| Webhook (per token) | 60 / minute | Redis |
| Manual run (per user) | 30 / minute | Redis |
| AI generate (per user) | 10 / hour | Redis |

**Implementation:** token bucket (for example Bucket4j with Redis) in a servlet filter. Return `429` with `Retry-After` and `X-RateLimit-*` headers.

**Resource guards (execution limits):** max nodes, max execution time, max retries, max concurrent executions per workflow/user, and email-send caps per user per hour, as defined in [06_WORKFLOW_ENGINE.md](06_WORKFLOW_ENGINE.md#18-engine-limits).

**Redis outage behavior:** fall back to a conservative in-memory limiter per instance rather than disabling limits.

---

## 10. Safe Execution (No Arbitrary Code)

| Rule | Detail |
|---|---|
| Closed set of operations | Only handlers registered in `ActionHandlerRegistry` can run |
| No scripting | No JavaScript, Groovy, SpEL, or reflection driven by user input |
| Path-only expressions | `{{ path }}` does lookups only; no calls, no operators ([06 §4](06_WORKFLOW_ENGINE.md#4-expressions-and-data-passing)) |
| Database action scope | Can touch **only** the `records` table (fixed in code); `collection` validated against `^[a-z0-9_-]{1,80}$`; **parameterized queries only**; user-supplied identifiers are never concatenated into SQL |
| Per-owner scope | Database actions are automatically scoped to the workflow owner's rows |
| Deserialization | Never use Java native deserialization on user data; configure Jackson without default typing |
| Email safety | Strip CR/LF from headers; validate recipients; limit recipients per message; enforce hourly send caps |
| Timeouts | Every action has a time limit; the whole execution has a deadline |

---

## 11. Input Validation

| Layer | Mechanism |
|---|---|
| Controllers | Bean Validation (`@Valid`, `@NotBlank`, `@Size`, `@Email`, custom constraints) on request DTOs |
| Definition | `WorkflowValidator` (structure, types, limits, graph rules) |
| Database | Types, `CHECK`, `NOT NULL`, `UNIQUE`, and foreign keys |
| Sort and filter | Whitelist sortable fields; reject others |
| JSON | Configure Jackson to fail on malformed input; cap request size (`server.tomcat.max-swallow-size`, `spring.servlet.multipart` if used) |
| Output | JSON only; user content is never returned as HTML |
| SQL | Spring Data JPA parameter binding; no string-built queries; native queries use named parameters |

---

## 12. AI Feature Security

| Risk | Control |
|---|---|
| AI output is untrusted | Parse as JSON, validate against the **same** validator as manual workflows |
| Prompt injection | System prompt defines the allowed schema; user text is delimited as data; the model has **no tools** and no access to secrets or other users' data |
| Secret exposure | Never send credentials, tokens, or other users' data to the LLM; send only the user's prompt and the node schema |
| Hallucinated IDs | The AI never sets `integrationId`; the UI asks the user to select one |
| Auto-activation | Not possible: drafts are not saved or active until the user approves |
| Cost and abuse | Rate limit (10/hour), prompt length cap (2000 chars), output token cap, request timeout |
| Privacy | Document that prompts are sent to a third-party provider; do not log full prompts at `INFO` |
| API key | Server-side only (`TRIGRID_LLM_API_KEY`); never exposed to the browser |

---

## 13. Logging, Auditing, and Data Protection

### 13.1 Masking

Mask values at write time for logs, step `input`/`output`, and error messages.

| Mask | Examples |
|---|---|
| Keys by name (case-insensitive) | `password`, `secret`, `token`, `authorization`, `api_key`, `apikey`, `cookie`, `set-cookie` |
| Patterns | `Bearer <token>`, `Basic <b64>`, long random strings in headers |
| Replacement | `"***"` |

### 13.2 Audit Events (structured logs)

| Event | Fields |
|---|---|
| Login success / failure / lockout | userId or email hash, IP, user agent |
| Password change / reset | userId |
| Workflow activate / deactivate / delete | userId, workflowId, version |
| Webhook token rotation | userId, workflowId |
| Credential create / update / delete | userId, credentialId (never the value) |
| SSRF block | userId, workflowId, blocked host |
| Admin actions | adminId, target |

### 13.3 Data Protection

- Minimize stored personal data (email, name only).
- Retention limits on execution data ([04_DATABASE_DESIGN.md](04_DATABASE_DESIGN.md#7-data-retention-and-growth)).
- Error responses carry a `traceId`, never stack traces.
- Backups, if used, are encrypted and access-controlled.

---

## 14. Transport and HTTP Security

| Control | Setting |
|---|---|
| HTTPS | Mandatory in production; HSTS (`max-age=31536000; includeSubDomains`) |
| CORS | Explicit allow-list of the frontend origin(s); no wildcard with credentials |
| CSRF | Not required for header-based Bearer auth. **Required** for the cookie-based refresh endpoint: it is `SameSite=Strict` and requires a custom header |
| Security headers | `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Permissions-Policy` minimal |
| Content Security Policy (frontend) | `default-src 'self'`; allow only required API origin; no inline scripts |
| Error pages | No default Whitelabel page or framework banner |
| Actuator | Only `health` and `info` exposed publicly; other endpoints require ADMIN or are internal-only |
| Swagger UI | Disabled in production |
| Database | Supabase: TLS required (`sslmode=require`); least-privilege role where possible; see [§14.1](#141-hosted-database-supabase) |

### 14.1 Hosted Database (Supabase)

| Control | Standard |
|---|---|
| Role of Supabase | Managed PostgreSQL only. No Supabase Auth, Storage, Realtime, or client SDK. The browser never receives a Supabase URL or key |
| Data API exposure | Tables live in schema `trigrid`, which is **not** exposed through Supabase's auto-generated API. The `anon` and `authenticated` roles have no privileges on it ([04 §10.4](04_DATABASE_DESIGN.md#104-dedicated-schema-and-data-api-exposure)) |
| Project keys | Trigrid uses **no** Supabase `anon` or `service_role` keys. If a project has them, never put them in the repository or the frontend bundle (`service_role` bypasses all access rules) |
| Database password | Only in backend environment variables; rotate it from the Dashboard if exposed |
| Transport | `sslmode=require` at minimum |
| Least privilege | Use a dedicated `trigrid_app` role with DML-only rights for the runtime connection; Flyway uses the owner role |
| Authorization | Enforced in the Java service layer (ownership in every query). Do not rely on RLS; if enabled as extra defense the app role needs `BYPASSRLS` or table ownership |
| Defense in depth for secrets | The AES master key is **never** stored in Supabase. The database holds only ciphertext, so a database leak alone does not reveal credentials ([§6](#6-credential-and-secret-encryption)) |
| Backups | The free plan has no automatic backups. Dumps contain personal data and encrypted credentials, so store them privately and encrypted |
| Access | Enable multi-factor authentication on the Supabase account; limit who can open the project Dashboard |

---

## 15. Frontend Security

| Risk | Control |
|---|---|
| XSS | React escapes by default; **never** use `dangerouslySetInnerHTML` with user or log data |
| Token storage | Access token in memory (Zustand), not `localStorage`; refresh token only in the HttpOnly cookie |
| Logs and payload display | Render as text or pretty-printed JSON inside `<pre>`; escape everything |
| Sensitive fields | Password inputs `type="password"`; no secrets in URLs or query strings |
| Route guards | UI guards improve UX only; the backend enforces all authorization |
| Runtime validation | TypeScript types are erased at build time. Validate untrusted data (API responses, loaded workflow definitions, AI drafts) with a schema library such as zod; do not cast it with `as` |
| Third-party scripts | Minimize; pin versions; use Subresource Integrity if loading from a CDN |
| Error display | Show friendly messages; show `traceId` for support, never raw server errors |

---

## 16. Dependency and Supply-Chain Security

| Practice | Tooling |
|---|---|
| Automated updates | GitHub Dependabot for Maven and npm |
| Vulnerability scanning | OWASP Dependency-Check (Maven) and `npm audit` in CI |
| Static analysis | CodeQL (GitHub) and SpotBugs or Error Prone |
| Secret scanning | GitHub secret scanning plus `gitleaks` in CI and as a pre-commit hook |
| Container hygiene | Minimal base image (for example Eclipse Temurin JRE slim), run as **non-root**, scan with Trivy |
| Pinning | Lock files committed (`package-lock.json`); pin Docker image tags |
| Review | New dependencies need a short justification |

---

## 17. Secrets and Configuration Management

| Secret | Where it lives |
|---|---|
| `TRIGRID_JWT_SECRET` | Environment variable / host secret manager |
| `TRIGRID_ENCRYPTION_KEY` | Environment variable / host secret manager |
| `TRIGRID_LLM_API_KEY` | Environment variable / host secret manager |
| Database password | Environment variable / host secret manager |
| SMTP credentials (platform emails) | Environment variable / host secret manager |

**Rules**

1. `.env` files are listed in `.gitignore`; commit only `.env.example` with fake values.
2. The application **fails to start** if required secrets are missing or too short.
3. Different secrets for `local`, `test`, and `prod`.
4. If a secret leaks (including in Git history), **rotate it**, not just delete the commit.
5. Never print configuration values at startup.

---

## 18. Security Checklist

Use this before every release.

**Authentication and access**
- [ ] BCrypt strength 12; no plaintext passwords anywhere
- [ ] JWT secret ≥ 256 bits from environment; `alg=none` rejected
- [ ] Login errors are generic; lockout works
- [ ] Every repository query for user-owned data includes the owner
- [ ] Cross-user access tests return `404`

**Secrets**
- [ ] Credentials encrypted with AES-256-GCM; API never returns secrets
- [ ] Webhook tokens stored hashed; shown once
- [ ] No secrets in logs, step data, errors, or the repository
- [ ] No Supabase keys in the frontend bundle; database password only in backend environment variables
- [ ] Schema `trigrid` is not exposed through Supabase's Data API; `anon` and `authenticated` roles have no access

**Outbound and execution safety**
- [ ] SSRF guard blocks private, loopback, link-local, and metadata addresses; DNS pinned
- [ ] Timeouts and size limits on every external call
- [ ] No script engines; expressions are path-only
- [ ] Database actions touch only the owner-scoped `records` table, with validated collection names and parameterized queries
- [ ] Execution limits and retry caps enforced

**Edge protection**
- [ ] Rate limiting on auth, webhook, API, and AI endpoints
- [ ] Webhook payload cap and signature verification (when enabled)
- [ ] HTTPS, HSTS, CORS allow-list, security headers
- [ ] Actuator and Swagger restricted in production

**AI**
- [ ] AI output validated like any user input; no auto-activation
- [ ] No secrets or foreign data sent to the LLM

**Pipeline**
- [ ] Dependency, secret, and container scans pass in CI
- [ ] Container runs as non-root

---

**Previous:** [← 06 · Workflow Engine](06_WORKFLOW_ENGINE.md)  |  **Next:** [08 · Implementation Roadmap →](08_IMPLEMENTATION_ROADMAP.md)

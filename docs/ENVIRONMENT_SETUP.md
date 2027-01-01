# Trigrid — Environment Setup

> Canonical variable list: the repo-root [`.env.example`](../.env.example) (backend +
> containers) and [`frontend/.env.example`](../frontend/.env.example) (Vite dev only).
> This document explains profiles, generation of secrets, and deployment values.
> **Never commit a filled-in `.env`.** `.gitignore` already excludes `.env*` (except
> the examples).

## Profiles

| Profile | File | Use | Notes |
|---|---|---|---|
| *(none)* | `application.yml` | Local runs with `local` added | Env-overridable everything; **dev defaults exist here — do not use bare in production** |
| `local` | `application-local.yml` | `mvn spring-boot:run -Dspring-boot.run.profiles=local` | SQL logging off, Swagger UI on |
| `prod` | `application-prod.yml` | Deployed containers / JARs | All secrets **required** (no defaults); Swagger off; rate limits forced on |
| `test` | `application-test.yml` | Automated tests only | Test-only dummy secrets; pollers throttled; never use outside tests |

The production Docker image forces `SPRING_PROFILES_ACTIVE=prod`. For a bare JAR
deployment you must pass it yourself:

```bash
java -jar trigrid-backend-1.0.0.jar --spring.profiles.active=prod
# or: SPRING_PROFILES_ACTIVE=prod java -jar trigrid-backend-1.0.0.jar
```

The backend **fails fast at boot** if `TRIGRID_JWT_SECRET` or
`TRIGRID_ENCRYPTION_KEY` is missing/malformed, and if `TRIGRID_CORS_ORIGINS` is empty
or contains wildcards. Error messages name the variable, never its value.

## Required secrets (production)

| Variable | Format | Generate |
|---|---|---|
| `TRIGRID_JWT_SECRET` | Base64, ≥32 decoded bytes | `openssl rand -base64 48` |
| `TRIGRID_ENCRYPTION_KEY` | Base64, exactly 32 bytes | `openssl rand -base64 32` |
| `TRIGRID_DB_PASSWORD` | Database password | From your PostgreSQL/Supabase project |

PowerShell equivalent for the two keys:

```powershell
[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))
```

> Prefer `openssl rand -base64 32` (Git Bash / WSL / most CI images have it).

### Key rotation (Phase 12)

`TRIGRID_ENCRYPTION_PREVIOUS_KEY` (optional): during rotation set a new
`TRIGRID_ENCRYPTION_KEY` + bump `TRIGRID_ENCRYPTION_KEY_VERSION`, put the old key in
`TRIGRID_ENCRYPTION_PREVIOUS_KEY`, restart (old ciphertexts stay readable), re-encrypt
credentials/connectors at leisure, then remove the previous key. See
`PHASE12_SECURITY_REVIEW.md` S-3.

## Core variables

| Variable | Default (local) | Production guidance |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | — (set `local`) | `prod` (forced in image) |
| `TRIGRID_DB_URL` | `jdbc:postgresql://localhost:5432/trigrid?currentSchema=trigrid` | Supabase **session pooler** URL with `sslmode=require`, or any PG17 JDBC URL. Note: Flyway wants a direct-capable connection — see `TRIGRID_FLYWAY_URL` |
| `TRIGRID_DB_USER` / `TRIGRID_DB_PASSWORD` | `trigrid` / `change-me-local` | Pool user (`postgres.<ref>` on Supabase session pooler) |
| `TRIGRID_FLYWAY_URL` / `TRIGRID_FLYWAY_USER` / `TRIGRID_FLYWAY_PASSWORD` | Falls back to `TRIGRID_DB_*` | Set to the **direct** connection if the pooler is transaction-mode (Flyway needs DDL/pool-releasing connections) |
| `TRIGRID_DB_POOL_SIZE` | `8` | Size with instance count × pool ≤ PG `max_connections` |
| `TRIGRID_CORS_ORIGINS` | `http://localhost:5173,http://127.0.0.1:5173` | Explicit public origin(s) of the frontend, comma-separated, **no wildcards** |
| `TRIGRID_PUBLIC_BASE_URL` | `http://localhost:8080` | Public base URL of the **backend** (webhook URLs are built from it) |
| `TRIGRID_FRONTEND_BASE_URL` | empty | Public frontend URL (OAuth callback redirects) |
| `PORT` | `8080` | Container/platform port (backend image sets 8080) |
| `TRIGRID_RATE_LIMITS_ENABLED` | `true` | Keep `true`; `prod` profile forces it |
| `TRIGRID_AUTH_RATE_PER_MINUTE` | `10` | Per-client auth attempts/minute (Phase 12) |

## Optional integrations

| Variable | Notes |
|---|---|
| `TRIGRID_OAUTH_GOOGLE_CLIENT_ID/SECRET`, `TRIGRID_OAUTH_SLACK_CLIENT_ID/SECRET`, `TRIGRID_OAUTH_GITHUB_CLIENT_ID/SECRET` | Per-provider OAuth apps; register redirect URI `<TRIGRID_PUBLIC_BASE_URL>/api/oauth/callback/<provider>`. Blank = provider shown as not configured |
| `SUPABASE_URL`, `SUPABASE_ANON_KEY` | Only for optional Google **sign-in** via Supabase Auth endpoint validation; URL is derived from `TRIGRID_DB_USER` (`postgres.<ref>`) when left empty |
| `TRIGRID_LLM_API_KEY`, `TRIGRID_LLM_MODEL`, `TRIGRID_LLM_BASE_URL`, `TRIGRID_LLM_TIMEOUT_SECONDS`, `TRIGRID_LLM_MAX_RETRIES`, `TRIGRID_LLM_REQUESTS_PER_MINUTE` | AI builder (any OpenAI-compatible provider). **Blank key/model disables AI endpoints** (503) with no effect elsewhere |
| `TRIGRID_INVITATION_TTL_DAYS` | Org invitation validity, 1–90 (default 7) |

## Frontend variables

| Variable | Where | Notes |
|---|---|---|
| `VITE_API_BASE_URL` | Dev: `frontend/.env`; Prod: Docker build-arg `TRIGRID_API_BASE_URL` in `docker-compose.prod.yml` | Public API base the browser calls. Default `/api` (same-origin behind the host proxy). **Never put secrets in `VITE_*` values — they ship in the public bundle** |

## Local development quick start

```bash
cp .env.example .env            # fill JWT/encryption secrets (openssl rand -base64 48 / 32)
cp frontend/.env.example frontend/.env
docker compose up -d postgres   # dev database only (redis/mailhog are optional dev tools)
cd backend && mvn spring-boot:run -Dspring-boot.run.profiles=local
cd frontend && npm install && npm run dev
```

See `README.md` for the full walkthrough and `DEPLOYMENT_GUIDE.md` for production.

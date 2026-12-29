# Trigrid

> **Build once. Automate everything.**

Trigrid is a full-stack workflow automation platform. Users design workflows visually with triggers, conditions, and predefined actions, and a Java 21 / Spring Boot execution engine runs them asynchronously with state-machine enforcement, retries, idempotency, and execution logging.

> **Current status:** Phase 1 (foundation and authentication) is implemented: registration, login, JWT-protected routes, profile and password management, the authenticated frontend shell, and OpenAPI-generated TypeScript types. Later phases follow [08_IMPLEMENTATION_ROADMAP.md](docs/08_IMPLEMENTATION_ROADMAP.md).

## Technology Stack

| Layer | Technologies |
|---|---|
| **Frontend** | React 18, TypeScript (strict), Vite, Tailwind CSS, React Flow (`@xyflow/react`), Axios, Zustand, Zod, Vitest, React Testing Library |
| **Backend** | Java 21, Spring Boot 3.4, Spring Security, Spring Data JPA / Hibernate, Maven, JWT, BCrypt, Flyway, OpenAPI (springdoc) |
| **Database** | PostgreSQL 17 (local Docker for dev/Testcontainers; hosted Supabase as **managed PostgreSQL only** in production) |
| **Infrastructure (Advanced)** | Redis 7, Apache Kafka, Docker & Docker Compose, GitHub Actions |

## Architecture Overview

Trigrid is a **modular monolith** with strict feature-based package boundaries:

- **Frontend (`frontend/`)**: Visual workflow editor, dashboard, execution monitoring, and API client. Communicates exclusively with the Spring Boot backend via REST/JSON. Never connects directly to Supabase.
- **Backend (`backend/`)**: Single deployable Spring Boot application organized by feature (`auth`, `user`, `workflow`, `trigger`, `execution`, `engine`, `action`, `integration`, `ai`, `notification`, `monitoring`, `security`, `common`, `config`).
- **Database (`trigrid` schema)**: Managed via Flyway migrations (`backend/src/main/resources/db/migration/`) with Hibernate `ddl-auto=validate`. In production, Supabase is used **only** as managed PostgreSQL (no Supabase Auth, Storage, Realtime, Data API, or client SDK).
- **Workflow Engine (`engine/`, `action/`, `execution/`)**: Decoupled from HTTP controllers and queue transport via `ExecutionJobQueue` (in-process adapter for MVP; Kafka adapter for Advanced).

## Folder Structure

```text
trigrid/
├── backend/
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/trigrid/
│       └── main/resources/db/migration/
├── frontend/
│   ├── package.json
│   └── src/
├── docker/
├── docs/                       # 10 architecture & design documents
├── .github/workflows/ci.yml
├── docker-compose.yml
├── .env.example
└── README.md
```

## Local Setup

1. **Copy environment templates:**
   - Copy `.env.example` to `.env` at the repository root and set local secrets. `TRIGRID_JWT_SECRET` (Base64, at least 32 decoded bytes) and `TRIGRID_ENCRYPTION_KEY` (Base64, exactly 32 decoded bytes) are required; the backend fails fast when either is missing or malformed. The `local` profile no longer embeds fallback secrets.
   - Copy `frontend/.env.example` to `frontend/.env`.
2. **Start local infrastructure (PostgreSQL, Redis, MailHog):**
   ```bash
   docker compose up -d
   ```
3. **Run the backend:**
   ```bash
   cd backend
   mvn spring-boot:run -Dspring-boot.run.profiles=local
   ```
4. **Run the frontend:**
   ```bash
   cd frontend
   npm install
   npm run dev
   ```

## Build & Test Commands

### Backend
```bash
cd backend
mvn test          # Unit tests + ArchUnit architecture checks
mvn verify        # Unit + integration tests + JaCoCo report
```

### Frontend
```bash
cd frontend
npm run typecheck # Strict TypeScript check (tsc --noEmit)
npm test          # Vitest + React Testing Library
npm run build     # Production build
```

## Documentation

All design specifications live in [`docs/`](docs/):
- [01 · Project Overview](docs/01_PROJECT_OVERVIEW.md)
- [02 · Requirements](docs/02_REQUIREMENTS.md)
- [03 · System Architecture](docs/03_SYSTEM_ARCHITECTURE.md)
- [04 · Database Design](docs/04_DATABASE_DESIGN.md)
- [05 · API Documentation](docs/05_API_DOCUMENTATION.md)
- [06 · Workflow Engine](docs/06_WORKFLOW_ENGINE.md)
- [07 · Security](docs/07_SECURITY.md)
- [08 · Implementation Roadmap](docs/08_IMPLEMENTATION_ROADMAP.md)
- [09 · Testing Strategy](docs/09_TESTING_STRATEGY.md)
- [10 · Development Guidelines](docs/10_DEVELOPMENT_GUIDELINES.md)
- [Phase 5 · Reliability](docs/PHASE5_RELIABILITY.md)
- [Phase 6 · Advanced Workflows](docs/PHASE6_ADVANCED_WORKFLOWS.md)
- [Phase 7 · External Integrations](docs/PHASE7_EXTERNAL_INTEGRATIONS.md)
- [Phase 8 · OAuth Application Connectors](docs/PHASE8_OAUTH_APPLICATION_CONNECTORS.md)
- [Phase 9 · AI Workflow Builder](docs/PHASE9_AI_WORKFLOW_BUILDER.md)
- [Phase 10 · Team Collaboration & Organizations](docs/PHASE10_TEAM_COLLABORATION.md)


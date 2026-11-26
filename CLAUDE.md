# CLAUDE.md — notification-platform

Multi-tenant campaign/notification service (Java 21, Spring Boot 3.5.16, PostgreSQL 16, Flyway, RabbitMQ or in-memory broker).
Take-home assessment for Appfuxion (Java Backend Developer). Package root: `com.appfuxion.notify`.

## Read first
- `ENGINEERING_NOTES.md` (decisions, failure scenarios, limitations, AI disclosure) and `docs/SCALING.md` (bottleneck analysis, load test).
- `docs/DECISIONS.md` — every judgement call made while building, with cost if wrong.
- Spec: `docs/superpowers/specs/2026-11-26-notification-platform-design.md`; plan: `docs/superpowers/plans/2026-11-26-notification-platform.md`.

## Layout
- `campaign/` — campaigns, CSV ingest (streaming), counters, completion sweeper. `delivery/` — jobs, dispatcher, worker, rules (suppression → dedup → DND), rate limit, circuit breaker, provider simulator, suppression API.
- `shared/` — tenancy/auth, outbox + relay, `MessageBroker` port (`InMemoryBroker`, `RabbitMessageBroker` when `notify.broker=rabbit`), logging/MDC, masking.
- The two contexts talk only through ports/events (`JobIntake`, `JobRetryPort`, `CampaignJobStats`, `CampaignOutcomes`, `CampaignEvents`). Keep it that way.
- Invariants: provider idempotency key = job id; unique (tenant, campaign, recipient); optimistic locking (`@Version`) on jobs; claim = lease + version CAS; counters updated once per batch and repaired exactly by the sweeper; a campaign is FAILED only when ALL its jobs failed.

## Commands
- Build + all tests + checkstyle: `./mvnw -B clean verify` (Windows: `mvnw.cmd -B clean verify`). Needs JDK 21 (`JAVA_HOME=C:\Program Files\Java\jdk-21.0.10`).
- Tests use Testcontainers (needs Docker Desktop running). To use an existing Postgres instead: set `TEST_DB_URL=jdbc:postgresql://localhost:5432/notify_test` (user/password `postgres`). If it is unset and Docker is off, ~64 integration tests error — that is environment, not a code bug.
- Docker-only tests (RabbitMQ): `./mvnw -B verify -Pdocker`.
- Everything on Windows, one command: `powershell -ExecutionPolicy Bypass -File scripts\verify-local.ps1` (add `-Benchmark` for the 100k load test).
- Run the app: `./mvnw spring-boot:run` (needs Postgres on 5432, db `notify_dev`), or `docker compose up -d --build --wait`.

## NOT executed where this was authored (verify these first on your machine)
RabbitMQ adapter and `RabbitIT`, Docker image build, `docker-compose.yml`, `.github/workflows/ci.yml`, Windows `.ps1` scripts, Testcontainers Postgres path, benchmark over RabbitMQ. Everything else (143 tests, checkstyle, packaged jar + smoke test, 100k load test) was run. Fix and report anything that fails; do not paper over it in the docs.

## Conventions
- Test first (watch it fail), smallest change, run the whole suite before committing. Update docs when behaviour or numbers change.
- Never commit secrets. Demo API keys (`acme-dev-key`, …) exist only with `DEV_SEED=true`; turn that off for anything real.
- Commit messages: imperative, one logical change each.
- Model choice (token cost): Sonnet for implementation and fixes, one Opus pass for a final review. Start a fresh session per task; this file carries the context.

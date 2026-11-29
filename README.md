# Notification Platform — Campaign Service

A multi-tenant service that sends large volumes of email / SMS / push notifications reliably against
**unreliable, rate-limited providers** (simulated: 50-200 ms latency, ~20% failures, 100 requests/min per channel).

Java 21 · Spring Boot 3.5 · PostgreSQL 16 · Flyway · RabbitMQ (or an in-memory broker) · Bucket4j · Resilience4j ·
virtual threads · transactional outbox.

| Document | What it is |
|---|---|
| [`ENGINEERING_NOTES.md`](ENGINEERING_NOTES.md) | Decisions, scaling, failure scenarios, limitations, AI assistance, what was and was not verified |
| [`docs/SCALING.md`](docs/SCALING.md) | 2M-recipient scenario, back-pressure, bottleneck analysis, measured load test |
| [`docs/system-design/System_Design.docx`](docs/system-design/System_Design.docx) | System design (Word) with architecture diagram |
| [`docs/superpowers/specs`](docs/superpowers/specs) | The approved design this was built from |

## Prerequisites

* JDK 21 (`java -version`). The Maven wrapper is included, so Maven is not needed.
* Either **Docker Desktop** (easiest, runs everything) or a local **PostgreSQL 16**.

## Run it

### Option A — everything with Docker Compose (app + PostgreSQL + RabbitMQ)

```bash
docker compose up -d --build --wait
bash scripts/smoke-test.sh        # creates a 20-recipient campaign and waits for COMPLETED
docker compose down -v
```

> Run on Windows 11 with Docker Desktop on 27 Nov 2026 via `scripts/verify-local.ps1`, which runs the whole
> chain and reports pass/fail (it passed).

### Option B — app on your machine, in-memory broker, PostgreSQL in Docker

```bash
docker run -d --name notify-pg -e POSTGRES_PASSWORD=postgres -e POSTGRES_DB=notify_dev -p 5432:5432 postgres:16
./mvnw spring-boot:run            # Windows: mvnw.cmd spring-boot:run
```

Flyway creates the schema on start. Defaults: `DB_URL=jdbc:postgresql://localhost:5432/notify_dev`,
`DB_USER=postgres`, `DB_PASSWORD=postgres`, `BROKER=memory` (`BROKER=rabbit` + `RABBIT_HOST` for RabbitMQ).
This path (packaged jar + local PostgreSQL + `scripts/smoke-test.sh`) was executed and passes.

Three demo tenants are seeded for local use (`DEV_SEED=false` turns this off; do that anywhere real):

| Tenant | API key | Notes |
|---|---|---|
| `acme` | `acme-dev-key` | normal tenant |
| `globex` | `globex-dev-key` | normal tenant |
| `platform` | `platform-dev-key` | `platform_admin`, may add global suppressions |

## Using the API

Every call except `/actuator/*` and `/provider/*` needs `X-Api-Key`. The tenant comes **only** from the key; another
tenant's ids return 404, and a `tenantId` in the request that differs from the key's tenant is a 403.

```bash
# 1. Create a campaign (multipart: JSON "metadata" + CSV "file"). Returns 202 immediately; ingest and sending are async.
printf 'recipientId,email,phone\nr1,a@example.com,+60123450001\nr2,b@example.com,+60123450002\n' > recipients.csv
curl -s -X POST localhost:8080/campaigns -H 'X-Api-Key: acme-dev-key' -H 'Idempotency-Key: demo-1' \
  -F 'metadata={"tenantId":"acme","name":"Black Friday","channel":"EMAIL","template":"Hello!","transactional":false};type=application/json' \
  -F 'file=@recipients.csv;type=text/csv'
# -> {"id":"<uuid>","status":"SCHEDULED"}
# optional metadata: "scheduleAt":"2026-12-01T09:00:00Z"; optional 4th CSV column "timezone" (e.g. Asia/Kuala_Lumpur)

# 2. Progress and breakdown
curl -s localhost:8080/campaigns/<uuid> -H 'X-Api-Key: acme-dev-key'

# 3. List / filter / search (status, channel, q, page, size)
curl -s 'localhost:8080/campaigns?status=RUNNING&channel=EMAIL&page=0&size=20' -H 'X-Api-Key: acme-dev-key'

# 4. Re-queue failed jobs of a campaign (not invalid recipients)
curl -s -X POST localhost:8080/campaigns/<uuid>/retry-failures -H 'X-Api-Key: acme-dev-key'   # 202 {"campaignId":..,"retried":N}

# 5. Opt a recipient out of a channel (a platform_admin may add "global":true)
curl -s -X POST localhost:8080/suppressions -H 'X-Api-Key: acme-dev-key' -H 'Content-Type: application/json' \
  -d '{"recipientId":"r1","channel":"SMS"}'

# 6. Who am I / operations
curl -s localhost:8080/tenants/me -H 'X-Api-Key: acme-dev-key'
curl -s localhost:8080/actuator/health
curl -s localhost:8080/actuator/prometheus | grep ^notify_
```

Campaign status flow: `SCHEDULED -> RUNNING -> COMPLETED`, or `FAILED` when every notification failed.
Notification status flow: `PENDING -> PROCESSING -> SENT / FAILED`, plus `SKIPPED` (opted out) and `DISCARDED`
(duplicate within 5 minutes); `PENDING` with a future time means delayed by quiet hours or waiting for a retry.

The simulated providers are `POST /provider/email/send`, `/provider/sms/send`, `/provider/push/send` with body
`{"idempotencyKey":"...","to":"...","content":"..."}`. Every simulated send is logged to the `provider_log` table;
nothing leaves the machine.

### Business rules (a simple rule engine)

| Rule | Level | Action | Where |
|---|---|---|---|
| Global suppression / opt-out | recipient | SKIP | per job |
| Deduplication (same message in last 5 min) | campaign | DISCARD | per job |
| DND window 22:00-08:00 recipient-local, SMS and Push, not transactional | channel | DELAY | per job |
| Credit check (campaigns and messages per plan) | tenant | REJECT (HTTP 422 `QUOTA_EXCEEDED`) | at campaign creation |

Logs are JSON and carry `tenantId`, `campaignId`, `notificationId`, `retryCount`, `status`, `correlationId`
(send/receive `X-Correlation-Id`). Phone numbers and emails are masked (`+60*******01`).

## Tests

```bash
export TEST_DB_URL=jdbc:postgresql://localhost:5432/notify_test   # a PostgreSQL you can create tables in (see below)
./mvnw -B verify          # unit + integration tests + checkstyle        (Windows: mvnw.cmd -B verify)
./mvnw -B verify -Pdocker # also the Testcontainers/RabbitMQ tests (needs Docker)
```

Without `TEST_DB_URL` the integration tests start a PostgreSQL container with Testcontainers (needs Docker).
Create the test database once with `createdb notify_test` (or `docker exec notify-pg createdb -U postgres notify_test`).
At the last full run: **143 tests, 0 failures, 0 checkstyle violations** (RabbitMQ tests excluded, see below).

## Load test

```bash
# terminal 1: fast simulated provider, so the pipeline (not the provider limit) is measured
./mvnw spring-boot:run -Dspring-boot.run.profiles=bench
# terminal 2
python scripts/loadtest.py --rows 100000 --base-url http://localhost:8080 --api-key acme-dev-key
```

Results and analysis: [`docs/SCALING.md`](docs/SCALING.md). With the real provider limit (100/min/channel) a
2-million-recipient campaign on one channel takes about 13.9 days no matter what; that document explains why.

## What has and has not been executed

Executed and passing where this was written: the 143 tests, checkstyle, the packaged jar against PostgreSQL, the smoke
test, and the 100,000-row load test. That environment had no Docker; the RabbitMQ adapter and its tests, the Docker
image, Docker Compose, the Windows scripts and the Testcontainers PostgreSQL path were then run on Windows 11 with
Docker Desktop on 27 Nov 2026 (`scripts/verify-local.ps1`: 146 tests pass with `-Pdocker`, smoke test passes). That run
found and fixed two bugs: the RabbitMQ adapter could not start (it injected `RabbitAdmin`; Spring Boot registers it as
`AmqpAdmin`), and the Windows smoke test sent malformed JSON (Windows PowerShell 5.1 strips quotes from native-command
arguments). The GitHub Actions workflow ran on GitHub on 29 Nov 2026: the first run failed on one test-isolation
issue (RabbitIT's Spring context kept background schedulers running against the shared test database); fixed in commit
`a6cecd5`, and run #2 passed both jobs. **Still not executed:** the benchmark over RabbitMQ. See the table in
`ENGINEERING_NOTES.md`.

## Layout

```
src/main/java/com/appfuxion/notify/
  campaign/   bounded context: campaign lifecycle, CSV streaming and ingest, quota, API
  delivery/   bounded context: rule engine, rate limiter, providers, retries, dispatcher, workers
  provider/   simulated email/SMS/push providers
  shared/     tenant security, events + outbox, messaging (in-memory and RabbitMQ), logging, web
src/main/resources/db/migration/   Flyway migrations (schema is never edited by hand)
scripts/      smoke-test, loadtest, verify-local
```

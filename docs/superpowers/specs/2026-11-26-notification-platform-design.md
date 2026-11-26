# Multi-Tenant Notification & Campaign Platform: Design

Date: 2026-11-26. Status: awaiting approval.

## 1. Intent

Masayu is applying for the (Java) Backend Developer role at Appfuxion. The Backend track of the take-home needs **Part 0 + Part 3 + Part 4 + Part 5**. The submission is due **Fri 27 Nov 2026**. Deliverables:

| Deliverable | Source |
|---|---|
| Public GitHub repo with working Spring Boot service | Part 3 |
| `README.md` with run instructions | Submission |
| `ENGINEERING_NOTES.md` (heavily evaluated, must disclose AI use) | Part 0 |
| Scaling implementation, bottleneck analysis, load-test script | Part 4 |
| System design document, **Microsoft Word (.docx)** with architecture diagram | Part 5 |
| Dockerfile, docker-compose, CI workflow | Part 6, added value only |

Why it matters: Masayu will probably have to defend this in an interview. The code must be something she can explain, and the notes must be honest about what is verified and what is not.

## 2. Goals, non-goals, anti-goals

**Goals**
- A correct, readable implementation of every Part 3 requirement: the 4 APIs, async 202 processing, retries with exponential backoff, idempotency, per-channel rate limit, streaming CSV, structured logs, and the 5-entity tenant-scoped model.
- Business rules through a small rule engine: suppression, quiet hours, credit check and dedup.
- DDD with rich entities and value objects. Event-driven design with a transactional outbox. Circuit breaker. Flyway. Tests.
- Part 4 with RabbitMQ, back-pressure, a bottleneck analysis and a runnable load-test script.

**Non-goals**
- Frontend, mobile and a full DevOps track. Docker and CI are included only as extras, not as the focus.
- Real SMTP, SMS or push integrations. Providers are simulated.
- Real authentication. Tenants are identified by API key, with no user accounts or OAuth.

**Anti-goals** (failing these makes it a failure even if it "works")
- Claiming anything was tested or benchmarked when it was not. Unverified parts are labelled as such.
- Duplicate sends under crash, retry or redelivery.
- Loading a CSV into memory.
- One tenant able to read or affect another tenant's data.
- Unexplained over-engineering. This is a **modular monolith**, not microservices.

## 3. Constraints and environment

- Java 21, Maven, Spring Boot 3.x, PostgreSQL 16. The sandbox has Java 21, Maven 3.9 and a local Postgres 16 server, and Maven Central is reachable.
- **No Docker daemon and no RabbitMQ in the sandbox.** Consequences:
  - Everything runs against real Postgres here, plus an **in-memory broker adapter** for tests.
  - The RabbitMQ adapter and the Testcontainers integration tests are written but **cannot be run here**. They are labelled "not executed in the authoring environment" in the README and notes.
  - The compose file, Dockerfile and CI workflow are written but not executed here.
- GitHub push is not possible from the sandbox. Masayu creates the public repo and pushes.

## 4. Approaches considered

The user chose approach B.

| | A. Postgres only (outbox + `SKIP LOCKED` workers) | **B. Postgres + RabbitMQ (chosen)** | C. Postgres + Kafka |
|---|---|---|---|
| Event-driven and outbox story | Weak: nothing to publish "to a broker" | Strong | Strong |
| Back-pressure | Manual | Natural: bounded queues, `reject-publish` overflow, consumer prefetch | Consumer pull, but lag management is manual |
| Ops and run weight | Lowest | Light | Heavy for a take-home |
| Fit for 2M-recipient batch jobs | OK | Good | Good, overkill |

## 5. Architecture

### 5.1 Shape

A single Spring Boot application with two bounded contexts, kept in separate packages, plus shared kernel code. They talk **only through domain events**, never through each other's repositories.

```
com.appfuxion.notify
 ├─ shared/       TenantId, CorrelationId, Channel, DomainEvent, outbox, logging, masking, tenant security
 ├─ campaign/     Campaign Management context: Campaign aggregate, upload & CSV ingest, rules (credit check), REST API
 ├─ delivery/     Notification Delivery context: NotificationJob aggregate, DeliveryAttempt, dispatcher, worker,
 │                rate limiter, retry policy, circuit breaker, rule engine (suppression / DND / dedup)
 └─ provider/     Simulated providers, REST: /provider/{email|sms|push}/send
```

### 5.2 Request and processing flow

1. **`POST /campaigns`** (multipart: metadata JSON and a CSV file)
   - Authenticate the tenant from the API key (`X-Api-Key`). The tenant is **derived from the key**, never trusted from the body. A `tenantId` in the body must match or the request gets 403.
   - **Stream** the upload to local disk (`UploadStore`) while counting rows and validating the header and the first rows. Memory use is O(1).
   - **Credit check (REJECT, synchronous):** campaigns this month < plan limit, and used messages + row count <= plan message limit. If it fails, return 422 `QUOTA_EXCEEDED`.
   - In **one transaction**, insert the Campaign (`SCHEDULED`) and an outbox row `CampaignCreated`.
   - Return **202 Accepted** with the campaign id. An optional `Idempotency-Key` header with unique `(tenant_id, key)` makes client retries safe.
2. **Outbox relay.** A poller reads unpublished outbox rows with `FOR UPDATE SKIP LOCKED`, publishes to a RabbitMQ topic exchange with publisher confirms, then marks them published. This is at-least-once delivery, so every consumer must be idempotent.
3. **Ingest consumer** (reacts to `CampaignCreated`). It streams the stored CSV in chunks of 1,000 and batch-inserts `recipient` and `notification_job` rows (`PENDING`) with `ON CONFLICT DO NOTHING`. A crash and re-delivery therefore resumes safely. Invalid rows (bad email or phone) become jobs in terminal `FAILED` with reason `INVALID_RECIPIENT` and are not retried. After the last chunk it sets `total_recipients`, writes `CampaignIngested`, and the campaign stays `SCHEDULED` until `scheduledAt <= now`, then becomes `RUNNING`.
4. **Dispatcher** (scheduled, per channel). Back-pressure gate: it only runs if the channel's delivery queue depth is below a high-water mark. It claims up to N due jobs, using `FOR UPDATE SKIP LOCKED` and setting `lease_until = now + lease`, and publishes **one batch message of job ids** (not one message per recipient) to `delivery.{channel}`. With batches of 500, 2M recipients is about 4,000 messages.
5. **Delivery worker** (consumer, prefetch 1, virtual threads). Per job:
   - **Claim (CAS):** `UPDATE ... SET status='PROCESSING', lease_until=... WHERE id=? AND status IN ('PENDING','PROCESSING') AND lease_until < now()`. If 0 rows are updated, someone else owns it and the job is skipped.
   - **Rule engine** (section 5.4). `SKIP`, `DISCARD` and `DELAY` end or reschedule the job here.
   - **Rate limit:** acquire a Bucket4j token for the channel (100/min). If no token is available within a short timeout, release the job with `next_attempt_at = now + wait`. This does **not** count as an attempt.
   - **Call the provider** over HTTP through a Resilience4j circuit breaker, passing the **job id as the idempotency key**. An open breaker also releases the job without counting an attempt.
   - Record a `DeliveryAttempt`. On success the job is `SENT`. On failure the job's `recordFailure(RetryPolicy)` method decides: exponential backoff with jitter (base 2s, x2, cap 5 min) back to `PENDING` with `next_attempt_at`, or `FAILED` after max 5 attempts.
   - In the same transaction, update the campaign counters and write the outbox events `NotificationSent` / `NotificationFailed` / `NotificationSkipped`. If this was the last non-terminal job, complete the campaign.
6. **`POST /campaigns/{id}/retry-failures`** (202). It resets terminal `FAILED` jobs to `PENDING` for that tenant's campaign, excluding `INVALID_RECIPIENT`, resets `retry_count`, and re-opens the campaign as `RUNNING`.

### 5.3 Idempotency, crash safety

Three independent layers:
1. **DB uniqueness:** `UNIQUE (tenant_id, campaign_id, recipient_id)` on `notification_job`, so re-ingest creates no duplicates.
2. **State machine plus CAS claim with lease:** two workers cannot own the same job. A crashed worker's lease expires and the job is picked up again.
3. **Provider-side idempotency key:** the simulated provider dedupes on the key (unique index in `provider_log`). If a worker dies after the provider accepts a message but before the DB commit, the retry returns the original result rather than sending again.

### 5.4 Rule engine

A small `RuleEngine` evaluates an ordered list of `Rule` objects over a `RuleContext` (job, recipient, tenant, campaign, clock). Each returns a `RuleDecision` (`ALLOW | SKIP | DELAY(until) | REJECT | DISCARD`, plus a reason). The first non-ALLOW decision wins.

| Rule | Level | Action | Implementation |
|---|---|---|---|
| Credit Check | Tenant | REJECT | At campaign creation. The tenant plan has `max_campaigns_per_month` and `max_messages_per_month`, with usage counters |
| Global Suppression | Recipient | SKIP | `suppression(recipient_id, channel, tenant_id NULLABLE)`. Both global entries (`tenant_id` NULL) and the tenant's own entries are honoured |
| DND Window | Channel | DELAY | SMS and PUSH only. Blocks 22:00 to 08:00 in the recipient's timezone and delays to 08:00 local. Exempt if the campaign is flagged `transactional` |
| Deduplication | Campaign | DISCARD | Same `(tenant, recipient, channel, content_hash)` already `SENT` or `PROCESSING` within 5 minutes |

### 5.5 Domain model (DDD)

- **Value objects:** `TenantId`, `CampaignId`, `RecipientId`, `EmailAddress`, `PhoneNumber` (E.164), `Channel`, `CorrelationId`, `MessageTemplate`, and `RetryPolicy` as an immutable policy.
- **Aggregates with behaviour:**
  - `Campaign` has `schedule()`, `markIngested(total)`, `start()`, `recordOutcome()`, `complete()` and `fail(reason)`, and enforces its own legal state transitions.
  - `NotificationJob` has `claim()`, `markSent()`, `skip(reason)`, `discard(reason)`, `delay(until)` and `recordFailure(policy)`, and enforces `PENDING → PROCESSING → SENT|FAILED` plus the terminal `SKIPPED` and `DISCARDED`.
- Services only orchestrate. Persistence is Spring Data JPA for aggregates and `JdbcTemplate` batching for bulk ingest, with a one-line justification in the notes.

### 5.6 Data model (Flyway)

`tenant`, `api_key`, `campaign`, `recipient`, `notification_job`, `delivery_attempt`, `outbox_event`, `suppression`, `provider_log`. Notes:
- `tenant_id` is on every table and indexed. Foreign keys are composite with `tenant_id`, so cross-tenant references are impossible at the DB level.
- Indexes: `notification_job(status, next_attempt_at)` partial for dispatch, `(tenant_id, campaign_id, status)`, `outbox_event(published, id)` partial.
- Check constraints on status columns.

### 5.7 Tenant isolation and API protection

- API key to tenant resolution in a filter. The tenant id is put in a request-scoped context and is required by every repository method. Lookups of another tenant's resource return 404.
- Per-tenant request rate limit on the API (Bucket4j), with consistent error bodies.
- Production hardening (Postgres RLS, key hashing and rotation, mTLS) goes in the notes rather than the code. Keys are stored as SHA-256 hashes.

### 5.8 Observability

- JSON logs with MDC fields `tenantId`, `campaignId`, `notificationId`, `retryCount`, `status`, `correlationId`. The correlation id is set from `X-Correlation-Id`, or generated when absent, and carried in RabbitMQ message headers.
- **PII masking** in a single `Masker` used by logging and by delivery-attempt records. Phones become `+60******34`, emails become `m***@y***.com`, and message bodies are never logged.
- Micrometer metrics on `/actuator/prometheus`: sent/failed/skipped counters, retry rate, queue depth, processing latency, rate-limiter wait time and circuit-breaker state.

### 5.9 Back-pressure (also Part 4)

1. Bounded RabbitMQ queues (`x-max-length`, `overflow=reject-publish`) with publisher confirms. A nack makes the relay and dispatcher back off.
2. The dispatcher gate checks queue depth before publishing, and the DB is the source of truth, so nothing is lost when the gate is closed.
3. Consumer prefetch of 1 batch and a bounded worker concurrency.
4. Outbox relay batch size and poll interval are capped.

### 5.10 Part 4, honest bottleneck analysis

The provider limit is the real bottleneck: **100 requests per minute per channel**. 2M recipients on a single channel takes about 20,000 minutes (~14 days) at that limit, no matter how fast our pipeline is. The analysis will say this plainly and describe the real-world mitigations (multiple provider accounts or sender pools, per-tenant sub-limits, a prioritization policy, batch/bulk provider APIs).

The load-test script measures the pipeline's **own** throughput with the provider limit and latency set high in a `bench` profile: CSV ingest rows/sec, dispatch jobs/sec, end-to-end completion, and where the next bottleneck sits (likely the campaign counter row under write contention). It is run with `python3 scripts/loadtest.py --rows N`, and the numbers shown in the docs come only from runs actually executed, with the environment stated.

### 5.11 Testing

- **Unit:** token-bucket limiting, retry and backoff policy, the job state machine, each rule and the rule engine, masking, and DND timezone edge cases such as 21:59, 22:00, 07:59 and 08:00 across zones and DST.
- **Integration (real Postgres, in-memory broker, run in the sandbox):** the full create→ingest→deliver→complete flow, crash/duplicate redelivery, idempotent re-ingest, tenant isolation, and `retry-failures`.
- **Testcontainers (Postgres + RabbitMQ):** written, tagged `docker`, **not run in the authoring environment**, and run in CI.

## 6. My calls, flagged for correction

These were not specified in the PDF. I made them as defaults, and any can be changed:

1. **Campaign statuses** stay `SCHEDULED / RUNNING / COMPLETED / FAILED` as in the PDF. Ingestion happens while a campaign is `SCHEDULED`. A campaign is `FAILED` if ingestion fails, the CSV is invalid or every job fails, and `COMPLETED` otherwise when no non-terminal jobs remain.
2. **CSV timezone:** the format is `recipientId,email,phone`. I add an **optional 4th column `timezone`** (IANA). When absent, the tenant's default timezone is used. This keeps the PDF's format valid.
3. **Transactional flag** is a campaign-level boolean on the create request.
4. **Suppression** accepts both global and tenant-scoped entries. A small `POST /suppressions` is added so the feature can be exercised.
5. **Rate limiter** is in-memory Bucket4j, correct for a single delivery instance. The multi-instance version (Bucket4j with Redis or Postgres) is described in the notes as the production change, not implemented.
6. **Counters** are updated per job in the delivery transaction. Sharded counters are the production change.
7. **Per-notification events** are emitted through the outbox as the PDF's examples imply. The cost (one extra insert per message) is called out in the notes.
8. **Auth:** API key per tenant as a simple credible mechanism, which also covers the "Authentication" optional enhancement.
9. **Circuit breaker** (Resilience4j) is included as it is both a backend expectation and an optional enhancement. Distributed tracing, websockets and caching are not built.

## 7. Left to the builder

Package and class naming details, exact SQL index shapes, controller response DTO layout, and logging configuration specifics, all within the constraints above.

## 8. Deliverable order, given the deadline

1. Project skeleton, migrations, domain model with unit tests.
2. Campaign API, streaming ingest, outbox, in-memory broker, and the delivery pipeline with the rules, rate limit, retry and breaker.
3. Integration tests against the real local Postgres.
4. RabbitMQ adapter, compose, Dockerfile, CI.
5. Load-test script and a real benchmark run.
6. ENGINEERING_NOTES.md, README, the Part 5 Word document with a diagram.
7. Final verification pass.

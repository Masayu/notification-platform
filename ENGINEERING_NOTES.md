# Engineering Notes

Backend track: Part 0 + Part 3 + Part 4 + Part 5, with the Part 6 deliverables as added value.
Companion documents: [`docs/SCALING.md`](docs/SCALING.md) (Part 4 analysis and measured load test),
[`docs/system-design/System_Design.docx`](docs/system-design/System_Design.docx) (Part 5, Word),
[`README.md`](README.md) (how to run).

A note on honesty: every statement below about behaviour was checked against the code or a test run. Where
something could **not** be run in the environment where this was written, it says so, and section 6 has a table
separating what was executed from what was not.

---

## 1. Architecture decisions and tradeoffs

**Modular monolith, two bounded contexts.** `campaign` (create campaigns, ingest recipients, quota, lifecycle) and
`delivery` (rules, rate limiting, providers, retries, notification state) live in one deployable but only talk through
ports and domain events (`JobIntake`, `JobRetryPort`, `CampaignJobStats`, `CampaignOutcomes`, `CampaignEvents`).
*Why not microservices:* the problem is one pipeline with one transactional store; splitting it adds network
failure modes and operational cost without removing a bottleneck. The seams are where a split would happen, and the
outbox already gives a durable event stream to split along. *Cost:* the boundary is enforced by convention and package
structure, not by a tool (there is no ArchUnit rule), and it leaks in one place: `campaign.app` imports
`delivery.domain.JobStatus`.

**PostgreSQL is the source of truth; the broker carries only ids.** A notification job's state lives in
`notification_job`. The queue message is a batch of job ids (`{"jobIds":[...]}`), so a lost or rejected message loses
nothing: the job is still `PENDING`/leased in the database and is re-offered. *Alternative rejected:* putting each
notification in the queue (Kafka-style) would make the broker the system of record and make retries, status queries and
`retry-failures` much harder. *Cost:* every job costs several database round trips (see the bottleneck analysis).

**Transactional outbox.** Domain events (`CampaignCreated`, `CampaignIngested`, `NotificationSent`,
`NotificationFailed`, `NotificationSkipped`, `CampaignCompleted`) are inserted into `outbox_event` in the same
transaction as the state change (`OutboxService` refuses to run without a transaction). `OutboxRelay` publishes them
with `FOR UPDATE SKIP LOCKED`, so several instances never publish the same row concurrently. Delivery to consumers is
at-least-once, so consumers are idempotent. *Cost:* up to ~200 ms event latency (poll interval) and polling load.

**Idempotency in four layers** ("a recipient never gets the same notification twice"):
1. `UNIQUE (tenant_id, campaign_id, recipient_id)` on `notification_job`: re-uploading or re-ingesting a CSV cannot
   create a second job (`POST /campaigns` also honours an `Idempotency-Key` header).
2. Compare-and-set claim: a worker takes a job with an optimistic-lock (`@Version`) update plus a lease; a second
   worker, a redelivered batch message or a crashed worker's leftovers cannot both own it.
3. The provider call carries the job id as its idempotency key; the simulator records it in `provider_log` (unique
   key), so a repeated call returns the original result instead of sending again.
4. A job in a terminal state is never reprocessed.

The honest guarantee is therefore "**at most one provider-accepted send per job**, assuming the provider honours
idempotency keys". Exactly-once delivery across a network and a database is not possible; if a real provider ignored
idempotency keys there would be a small window (provider accepted, our commit not yet done) in which a crash causes a
duplicate. The crash test below exercises precisely that window against the simulator.

**Rule engine, fixed order.** `Suppression (SKIP) -> Deduplication (DISCARD, 5 min) -> DND (DELAY until 08:00 local)`
are evaluated per job by `RuleEngine`; `Credit Check (REJECT)` runs at campaign creation, under a row lock on the
tenant, because it is a tenant-level rule (campaign count and message count against the plan). Quiet hours apply to SMS
and Push only and not to transactional messages (suppression still does). Each rule is a small class with a unit
test.

**Rich domain model.** `Campaign` and `NotificationJob` own their state machines (`markProcessing`, `markSent`,
`recordFailure`, `releaseWithoutAttempt`, `delay`, `finish`...) and throw on illegal transitions; value objects
(`TenantId`, `CampaignId`, `RecipientId`, `EmailAddress`, `PhoneNumber`, `Channel`) validate on construction. The
services are thin orchestration.

**Back-pressure and rate limiting.** Eight layers, described with numbers in `docs/SCALING.md`: API limit, streaming
ingest, credit check, dispatcher high-water gate, bounded RabbitMQ queues with `reject-publish` and publisher
confirms, consumer prefetch 1 plus a concurrency semaphore, a per-channel Bucket4j token bucket (100/min), and a
circuit breaker per channel.

**Virtual threads** (Java 21) for the delivery workers and the in-memory broker's consumers: the work is
I/O-bound (database and provider calls), so a blocking style scales without a thread-pool tuning exercise.

**Spring Boot 3.5.x, not 4.x.** Boot 4 exists; 3.5 was chosen because the libraries used here (Bucket4j,
Resilience4j, Testcontainers, the logstash encoder) are most proven on it. Low-cost to revisit.

**Two decisions the load test forced** (details in `docs/SCALING.md`): circuit-breaker window 100 calls / minimum
50 instead of 20 (20% provider failures tripped a 20-call window), and campaign counters updated once per batch,
with a sweeper to complete a campaign and repair counters, because updating the campaign row per job serialised all
workers on one lock.

## 2. How the system scales

* **Ingest** streams the CSV row by row (Commons CSV) into batched JDBC inserts; memory is constant. Tests scan a
  2,000,000-row file and ingest 150,000 rows under `-Xmx384m`. Measured end-to-end ingest: about 13,000 rows/s on a
  2-vCPU sandbox.
* **Delivery** is pull-based: the dispatcher leases due jobs (`FOR UPDATE SKIP LOCKED`), shares each pass
  round-robin over RUNNING campaigns so one large campaign cannot starve others, and publishes batches of 100 ids.
  Workers process a batch on virtual threads.
* **Horizontal scale:** leases, `SKIP LOCKED`, the optimistic-lock claim and idempotent scheduled tasks mean extra
  service instances are safe. **Not yet horizontally correct:** the rate limiter (section 4).
* **Provider limit dominates.** 2,000,000 recipients on one channel at 100/min is 13.9 days; no design inside this
  service changes that. The service's job is to stay inside the limit, lose nothing and keep other tenants moving.
* **Measured pipeline capacity:** 668 jobs/s average (1,054 peak) on a 2-vCPU box shared with PostgreSQL and the
  load generator, in-memory broker, 20% simulated failures. Not a production figure.
* 10M notifications/day (about 116/s average) and many tenants: see the Part 5 document for the target architecture.

## 3. Failure scenarios considered

Each is covered by an automated test (names in `src/test/java`) unless marked.

| Scenario | Behaviour | Test |
|---|---|---|
| Worker crashes after the provider accepted, before the DB commit | job is `PROCESSING` with an expired lease; the dispatcher re-leases it; the provider returns the original result for the same idempotency key; exactly one `provider_log` row, one attempt, counters correct | `workerThatDiedAfterTheProviderAcceptedIsRecoveredWithoutASecondSend` |
| Job owned by a live worker | left alone | `jobWithALiveLeaseOwnedByAnotherWorkerIsLeftAlone` |
| Broker redelivers a batch | no duplicate sends | `redeliveredBatchMessageDoesNotSendTwice` |
| Provider returns 5xx / times out (15-25%) | exponential backoff with jitter (2 s doubling, capped 5 min), max 5 attempts, then `FAILED`; `POST /campaigns/{id}/retry-failures` resets them (never an invalid-recipient row, never another tenant's) | `failuresRetryWithBackoffThenFailFinallyAndRetryFailuresRecovers`, `retryFailuresOfAnotherTenantsCampaignIs404AndChangesNothing` |
| Provider rate limit (100/min/channel) | token bucket; a job that cannot get a token is released *without consuming a retry* | `DeliveryRateLimitIT` (exactly 10 sent at a limit of 10, the rest pending with `retry_count` 0) |
| Provider down | breaker opens after 50 failures in 100 calls; dispatcher stops leasing for that channel; jobs in flight are released, no retry consumed; probes after 30 s | `ProviderCircuitBreakersTest`, `dispatcherLeavesJobsAloneWhileTheBreakerIsOpen`, `openCircuitBreakerReleasesJobsWithoutConsumingARetry` |
| Retry storm | backoff is jittered and capped; retries consume the same rate limiter and the same breaker; nothing retries in a tight loop | `RetryPolicyTest`, pipeline tests |
| Queue full / broker saturated | publish rejected, leases returned, jobs remain `PENDING`, nothing lost | `fullQueueRejectsPublishButNoJobIsLost`, `dispatcherStopsWhenTheQueueIsAboveTheHighWaterMark`; RabbitMQ variant in `RabbitIT` (executed 27 Nov 2026, see section 6) |
| Worker dies after jobs commit but before the campaign counters update | sweeper completes the campaign and recomputes counters exactly | `CampaignCompletionSweeperIT` |
| Bad CSV | wrong header or empty file rejected at upload; a bad row (malformed email, SMS row without a phone) becomes a non-retriable `FAILED(INVALID_RECIPIENT)` job and is counted; a duplicate `recipientId` in one file yields one job; a campaign whose recipients are all invalid fails immediately | `CsvStreamScannerTest`, `IngestIT` |
| Recipient opted out | `SKIPPED`, never `FAILED`, per tenant or global | `SuppressionApiIT`, pipeline tests |
| SMS during quiet hours | `DELAY` until 08:00 in the recipient's timezone (tenant's if none), transactional exempt | `smsInQuietHoursIsDelayedUntilEightLocalUnlessTransactional` |
| Same message within 5 minutes | `DISCARDED` | pipeline tests |
| Tenant tries to read or influence another tenant | 404 for foreign ids; tenant comes only from the API key, never from the request body; composite tenant foreign keys in the schema | `TenantSecurityIT`, `SchemaIT` |
| Tenant exceeds plan | rejected at creation | `CampaignApiIT` |
| Database unavailable | **Not tested.** Requests fail; no state is lost because nothing is acknowledged before commit. |  |
| Whole instance restart mid-campaign | covered by the same lease mechanism as a worker crash; **no end-to-end restart test** |  |

## 4. Known limitations

These are real, and ordered roughly by how much they would matter in production.

1. **The rate limiter is per instance.** Bucket4j state is in memory. Two service instances would each allow 100/min
   and exceed the provider's limit. Today: run one delivery instance. Production: a shared limiter (Bucket4j over
   Redis/PostgreSQL) or a single leader per channel.
2. **Uploaded CSVs are stored on local disk** (`LocalUploadStore`) and read by the ingest consumer, so several
   instances would need a shared volume. Production: object storage.
3. **Demo API keys are seeded by default** (`notify.dev-seed=true`, keys `acme-dev-key` etc.) so that a fresh clone
   works. Set `DEV_SEED=false` anywhere real. There is no key rotation, expiry or scopes; keys are stored only as
   SHA-256 hashes.
4. **No retention or archival job.** The data strategy (partitioning `notification_job` and `delivery_attempt`,
   archiving terminal rows) is designed in the Part 5 document but not implemented.
5. **Campaign counters can lag after a worker crash** until the campaign completes (the sweeper then makes them
   exact). They are exact in normal operation.
6. **No message template engine.** The template is sent as given; there is no personalisation, and message bodies
   are never logged or stored beyond the campaign's template.
7. **Push is addressed by `recipientId`**; there is no device-token registry.
8. **Recipient timezone** comes from an optional fourth CSV column `timezone`; without it the tenant's timezone is
   used. The brief's CSV format has no timezone column.
9. **Single ingest per campaign, no resume of a half-ingested file** (a failed ingest marks the campaign failed; the
   upload can be resubmitted with a new idempotency key).
10. **Provider simulation is in the same application** (`/provider/*`), reached over HTTP on the loopback by default
    so the real client path (timeouts, breaker, rate limiter) is used. Real providers would also send delivery
    receipts (webhooks), which are not modelled.
11. **No UI** (backend track). The `X-Correlation-Id` header is propagated into logs; there is no distributed
    tracing.
12. Module boundaries are conventions, not enforced (see section 1).

## 5. What would change in production

* Shared rate limiter and a leader or partition per channel (limitation 1); object storage for uploads (2).
* RabbitMQ with quorum queues, TLS, dead-letter queue monitoring and alerts (the adapter already dead-letters a
  message after one failed redelivery), or Kafka if event replay becomes a requirement.
* Partition `notification_job`/`delivery_attempt` by month, archive terminal rows to cold storage, a documented
  retention policy per tenant for GDPR; read replicas for the reporting queries; connection pooler.
* Secrets from a secrets manager; API key rotation and scopes; mTLS or JWT for service-to-service; WAF and an API
  gateway in front; production profile that refuses to start with `dev-seed=true`.
* Real provider adapters with credentials per tenant, webhooks for delivery receipts, and per-provider limits that
  come from configuration, not constants.
* Observability: the metrics already exposed (`notify_notifications_total`, `notify_retry_total`,
  `notify_queue_depth`, `notify_processing_seconds`, `notify_ratelimit_wait_seconds`, `notify_circuit_state`,
  `notify_events_total`) feed dashboards and alerts (backlog growth, failure rate, breaker open, sweeper activity);
  add OpenTelemetry tracing and SLOs.
* Weighted fairness between tenants (today the sharing is equal round-robin); autoscaling on queue depth.
* Benchmark on the real stack (separate database host, RabbitMQ) and tune from measurements.

## 6. What parts used AI assistance

**Almost all of this repository was produced with AI assistance.** The tool was Claude (Anthropic, model Claude
Sonnet 5.5) driven through Claude Code in a single long supervised session: it wrote the Java source, the Flyway
schema, the tests, the Dockerfile/compose/CI/scripts, `docs/SCALING.md`, the Part 5 document and these notes.

What was human-directed and what was AI-generated:

* **Human decisions:** choosing the backend track and Part 6 as a bonus; choosing, among three presented approaches,
  PostgreSQL + RabbitMQ with a modular monolith and a transactional outbox; approving the written design before any
  code; the target repository; the execution method.
* **AI-made decisions** (each is recorded with its reason and cost-if-wrong in the working ledger and summarised in
  the final hand-over message): library versions, schema details, package layout, retry constants, breaker thresholds,
  the batch-level counter update and sweeper, all test cases, all prose in the documents.
* **AI process:** test-first for the behaviour tests (the failing test was run before the code), root-cause
  investigation of the two defects the load test exposed, and a final whole-branch self-review by the same model
  (not an independent reviewer).

What this means for you as a reader: treat the claims here as evidence you can check, not as authority. The table
below is the honest boundary of what was verified.

| Area | Status |
|---|---|
| 143 automated tests (143 plain, 146 with the Docker tests) (unit + integration against a real PostgreSQL 16, in-memory broker), checkstyle: 0 violations | **Executed, passing** (the last full `./mvnw -B verify`) |
| Packaged jar started against PostgreSQL; `scripts/smoke-test.sh` creates a 20-recipient campaign that reaches `COMPLETED` | **Executed, passing** |
| Load test, 100,000 recipients, `bench` profile (numbers in `docs/SCALING.md`) | **Executed** (2 vCPU sandbox, in-memory broker) |
| Two defects found by the load test, fixed test-first | **Executed** |
| `RabbitMessageBroker`, `RabbitTopology`, `RabbitIT` (Testcontainers) | **Executed, passing** (Windows 11 + Docker Desktop, 27 Nov 2026; after fix 1 below) |
| Docker image build, `docker compose up`, container health checks | **Executed, passing** (same run) |
| `scripts/verify-local.ps1`, `scripts/smoke-test.ps1` (Windows) | **Executed, passing** (same run; after fix 2 below) |
| Testcontainers PostgreSQL path of the integration tests (used when `TEST_DB_URL` is unset) | **Executed, passing** (same run: 146 tests with `-Pdocker`) |
| GitHub Actions workflow (`build` and `docker` jobs) | **Executed, passing** (GitHub, 29 Nov 2026; run #2, after fix 3 below) |
| Benchmark over RabbitMQ | **Not executed** |

The run on 27 Nov 2026 (`scripts/verify-local.ps1`, ending in `ALL CHECKS PASSED`) found two bugs, both fixed:

1. `RabbitMessageBroker` injected `RabbitAdmin`, but Spring Boot's auto-configuration declares the bean as `AmqpAdmin`,
   so with `notify.broker=rabbit` the application context failed to start (all three `RabbitIT` tests errored). The
   adapter now depends on `AmqpAdmin`.
2. `scripts/smoke-test.ps1` passed the campaign metadata JSON inline to `curl.exe`; Windows PowerShell 5.1 strips the
   double quotes from native-command arguments, so the server answered HTTP 400. The JSON is now sent from a temp file.

The first CI run on GitHub (29 Nov 2026) found a third, test-only bug:

3. `RabbitIT` enables the schedulers and RabbitMQ listeners, and Spring cached its context after the class, so they
   kept running against the shared test database. A later class, `CampaignApiIT`, then saw its campaigns ingested and
   started (`status=RUNNING` filter: expected 0, was 3), and its truncate cleanup could deadlock. It failed only in some
   test orders. Reproduced locally, fixed in `a6cecd5` with `@DirtiesContext(AFTER_CLASS)` on `RabbitIT`; run #2
   passed both jobs.

`scripts/verify-local.ps1 -Benchmark` runs the remaining benchmark over RabbitMQ.

**My approach.** I chose the PostgreSQL + RabbitMQ approach from three options and approved the design. The stack is
Java 21 with Spring Boot, PostgreSQL with Flyway migrations, and virtual threads so blocking
provider calls stay cheap. I used Bucket4j for the 100-requests-a-minute-per-channel limit and Resilience4j for
per-channel circuit breakers. Retries use our own backoff policy, stored in the database so they survive a restart.
For messaging I picked PostgreSQL plus RabbitMQ over Kafka: a transactional outbox writes events in the same
transaction as the data, and a relay publishes them to RabbitMQ after commit. RabbitMQ is lighter than Kafka and fits
the "events after commit" requirement. Consumers take one message at a time with manual acks, and a bounded queue and
dispatcher gate give back-pressure, so a slow provider slows the pipeline and nothing grows without limit.

**What I ran and found.** I ran the full verification on Windows with Docker Desktop, found two real bugs (the
RabbitMQ bean type and PowerShell quoting in the smoke test), and my Claude Code session fixed them under my review and
re-ran the tests. The first CI run on
GitHub then failed on a test-isolation problem, which I also had fixed, and the second run passed both jobs.

**What I'd improve.** Accepted CSV files are kept on local disk after ingest and never cleaned up. With more time I
would move them to object storage and add a retention job that removes old uploads and old finished jobs, so storage
and the jobs table don't grow without limit. This matters most for large campaigns, because a 2-million-row CSV is
stored once per campaign and the jobs table gets a row for every recipient.

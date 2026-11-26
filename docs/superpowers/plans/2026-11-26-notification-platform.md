# Notification & Campaign Platform Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the Backend-track take-home (Parts 0, 3, 4, 5): a multi-tenant Spring Boot campaign/notification service with async delivery, plus notes, scaling write-up and a Word system design.

**Architecture:** Modular monolith, two bounded contexts (`campaign`, `delivery`) plus `shared` and a simulated `provider`, communicating through domain events via a transactional outbox and a `MessageBroker` port (in-memory adapter for tests/dev, RabbitMQ adapter for production). PostgreSQL is the source of truth; delivery is pull-gated by queue depth.

**Tech Stack:** Java 21 (virtual threads), Spring Boot 3.5.16, Maven wrapper, PostgreSQL 16 + Flyway, Spring Data JPA + JdbcTemplate batching, Bucket4j, Resilience4j, Commons CSV, Micrometer, logstash-logback-encoder, Spring AMQP, JUnit 5 + AssertJ + Testcontainers.

**Spec:** `docs/superpowers/specs/2026-11-26-notification-platform-design.md`

## Global Constraints

- Base package `com.appfuxion.notify`; sub-packages `shared`, `campaign`, `delivery`, `provider`. `campaign` and `delivery` never import each other's repositories; they interact only through events (`DomainEvent`) and ids.
- Java 21, Spring Boot 3.5.16, PostgreSQL 16, Flyway migrations only (no manual SQL, `ddl-auto=validate`).
- Providers: latency 50-200 ms, failure rate 15-25 %, rate limit 100 requests/min **per channel**.
- Job statuses: `PENDING → PROCESSING → SENT | FAILED`, plus terminal `SKIPPED`, `DISCARDED`. Campaign statuses: `SCHEDULED | RUNNING | COMPLETED | FAILED`.
- Retry: exponential backoff (base 2 s, x2, cap 5 min, jitter), max 5 attempts. Dedup window 5 min. DND window 22:00-08:00 recipient-local, SMS and PUSH only, transactional exempt.
- Every table has `tenant_id`; every repository method takes a `TenantId`. Cross-tenant lookups return 404.
- CSV is processed row-by-row (streaming); never `readAll`/`List<String>` of the file.
- API returns **202 Accepted** for `POST /campaigns` and `POST /campaigns/{id}/retry-failures`.
- Logs: JSON with MDC `tenantId, campaignId, notificationId, retryCount, status, correlationId`; PII masked via `Masker`; message bodies never logged.
- Claims in README/notes only for what was actually executed. RabbitMQ adapter, Testcontainers tests, compose, Dockerfile and CI are "not executed in the authoring sandbox" until the user confirms a local run.
- Commit style: Conventional Commits; commits end with the attribution lines from the session system reminder.

## Review Focus

1. CSV with UTF-8 BOM, CRLF, quoted commas, blank lines or only a header → header-only is rejected (422), BOM/CRLF/quotes parse correctly. (Task 8)
2. Duplicate `recipientId` inside one CSV, and re-ingest after a crash → exactly one job per recipient, no error. (Task 9)
3. Recipient missing the field the channel needs (SMS without phone, EMAIL without email) or bad timezone string → job `FAILED` with `INVALID_RECIPIENT`, never retried, falls back to tenant timezone for bad timezone. (Task 9)
4. Tenant B asking for tenant A's campaign / retry-failures / suppression → 404 and nothing changes. (Task 6)
5. Same broker message delivered twice, and a crash after provider success but before DB commit → no second send, counters not double-counted. (Task 11)

---

### Task 1: Project skeleton, schema, test harness

**Files:**
- Create: `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/wrapper/*` (via `mvn wrapper:wrapper -Dmaven=3.9.11`), `.gitignore`
- Create: `src/main/java/com/appfuxion/notify/NotifyApplication.java`
- Create: `src/main/resources/application.yml`, `src/main/resources/db/migration/V1__init.sql`
- Test: `src/test/java/com/appfuxion/notify/support/PostgresIntegrationTest.java`, `.../SchemaIT.java`

**Interfaces:**
- Produces: abstract `PostgresIntegrationTest` (`@SpringBootTest`, uses env `TEST_DB_URL`/`TEST_DB_USER`/`TEST_DB_PASSWORD` when set, otherwise a Testcontainers `postgres:16`; truncates all tables `@BeforeEach`). Tables per spec 5.6: `tenant(id, name, timezone, plan_max_campaigns_per_month, plan_max_messages_per_month, used_campaigns, used_messages, usage_month)`, `api_key(key_hash, tenant_id)`, `campaign`, `recipient(tenant_id, campaign_id, recipient_id, email, phone, timezone)`, `notification_job(id uuid, tenant_id, campaign_id, recipient_id, channel, status, retry_count, next_attempt_at, lease_until, failure_reason, content_hash, updated_at)` with `UNIQUE(tenant_id, campaign_id, recipient_id)`, `delivery_attempt`, `outbox_event(id bigserial, tenant_id, type, payload jsonb, correlation_id, published bool, created_at)`, `suppression(tenant_id nullable, recipient_id, channel)`, `provider_log(idempotency_key unique, channel, masked_to, status)`, `campaign.idempotency_key` with `UNIQUE(tenant_id, idempotency_key)`. Composite FKs include `tenant_id`; CHECK constraints on status/channel; partial index `notification_job(status, next_attempt_at)`.

- [ ] **Step 1: Write `SchemaIT.migrationsCreateAllTablesAndConstraints`** asserting all nine tables exist and that inserting two `notification_job` rows with the same `(tenant_id, campaign_id, recipient_id)` throws `DuplicateKeyException`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=SchemaIT` → FAIL (no project).
- [ ] **Step 3: Create pom (Boot parent 3.5.16; starters web, validation, data-jpa, actuator, amqp; flyway-core + flyway-database-postgresql; postgresql; bucket4j-core; resilience4j-spring-boot3 + aop; commons-csv; micrometer-registry-prometheus; logstash-logback-encoder; test: spring-boot-starter-test, testcontainers postgresql/rabbitmq/junit-jupiter), the application class, `application.yml` (`spring.threads.virtual.enabled=true`, `spring.jpa.hibernate.ddl-auto=validate`), and `V1__init.sql`.**
- [ ] **Step 4: Run** `./mvnw -q test -Dtest=SchemaIT` against local Postgres (`TEST_DB_URL=jdbc:postgresql://localhost:5432/notify_test`) → PASS.
- [ ] **Step 5: Commit** `feat: project skeleton and v1 schema`.

### Task 2: Shared kernel: value objects and masking

**Files:** Create `shared/domain/{TenantId,CampaignId,RecipientId,EmailAddress,PhoneNumber,Channel,CorrelationId,InvalidValueException}.java`, `shared/logging/Masker.java`; Test: `shared/domain/ValueObjectsTest.java`, `shared/logging/MaskerTest.java`.

**Interfaces:**
- Produces: `record TenantId(String value)` (`of(String)`, pattern `^[a-z0-9][a-z0-9-]{2,63}$`), `record CampaignId(UUID value)`, `record RecipientId(String value)` (non-blank ≤128), `record EmailAddress(String value)` (`of`), `record PhoneNumber(String e164)` (`of`, `^\+[1-9]\d{7,14}$`), `enum Channel {EMAIL, SMS, PUSH}`, `Masker.maskEmail(String)`, `Masker.maskPhone(String)`, `Masker.maskAny(String)`. All `of` methods throw `InvalidValueException`.

- [ ] **Step 1: Tests:** `TenantId.of("Acme")` throws; `PhoneNumber.of("+60123456789")` ok, `"0123"` throws; `Masker.maskPhone("+60123456789")` equals `"+60******89"`; `Masker.maskEmail("masayu@yahoo.com")` equals `"m***@y***.com"`; `maskEmail(null)` returns `"***"`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest='ValueObjectsTest,MaskerTest'` → FAIL.
- [ ] **Step 3: Implement** the records/enum/utility as above.
- [ ] **Step 4: Run** same command → PASS. **Step 5: Commit** `feat(shared): value objects and PII masker`.

### Task 3: Rich domain: Campaign, NotificationJob, RetryPolicy

**Files:** Create `campaign/domain/{Campaign,CampaignStatus}.java`, `delivery/domain/{NotificationJob,JobStatus,RetryPolicy,FailureOutcome}.java`; Test: `campaign/domain/CampaignTest.java`, `delivery/domain/{NotificationJobTest,RetryPolicyTest}.java`.

**Interfaces:**
- Produces:
  - `RetryPolicy(int maxAttempts, Duration base, double multiplier, Duration cap)`; `static RetryPolicy defaults()` = (5, 2s, 2.0, 5min); `Duration backoff(int retryCount)`; `Duration backoffWithJitter(int retryCount, DoubleSupplier random01)` (±20 %).
  - `NotificationJob` (JPA entity, public getters only): `static create(TenantId, CampaignId, RecipientId, Channel, String contentHash)`, `void markProcessing(Instant now, Duration lease)` (legal only from PENDING, or PROCESSING with expired lease), `void markSent()`, `void skip(String reason)`, `void discard(String reason)`, `void delay(Instant until)`, `void releaseWithoutAttempt(Instant next)`, `FailureOutcome recordFailure(String reason, RetryPolicy p, Instant now, DoubleSupplier rnd)` returns `RETRY_SCHEDULED` or `FAILED_FINAL` and increments `retryCount`; illegal transitions throw `IllegalStateException`.
  - `Campaign` (JPA entity): `static create(TenantId, String name, Channel, String template, Instant scheduledAt, boolean transactional, String idempotencyKey)`; `markIngested(int total)`, `start(Instant now)` (SCHEDULED→RUNNING if ingested and due), `recordOutcome(JobStatus)`, `boolean allJobsTerminal()`, `complete()`, `fail(String reason)`, `reopenForRetry(int retriedCount)`.

- [ ] **Step 1: Tests:** backoff sequence 2s, 4s, 8s, 16s, 32s for retryCount 0..4 and capped at 5 min; `recordFailure` on 5th failure returns `FAILED_FINAL`, on 4th `RETRY_SCHEDULED` with `nextAttemptAt` in `[now+0.8*backoff, now+1.2*backoff]`; `markSent()` from `SENT` throws; `Campaign.start` before ingest is a no-op, `complete()` when jobs outstanding throws; `fail()` records reason.
- [ ] **Step 2: Run** `-Dtest='CampaignTest,NotificationJobTest,RetryPolicyTest'` → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS. **Step 5: Commit** `feat(domain): campaign and notification job aggregates`.

### Task 4: Rule engine and the four rules

**Files:** Create `delivery/rules/{Rule,RuleEngine,RuleContext,RuleDecision,Action,SuppressionRule,DndWindowRule,DeduplicationRule}.java`, `campaign/rules/CreditCheckRule.java`, ports `delivery/rules/{SuppressionLookup,RecentSendLookup}.java`; Test: `RuleEngineTest`, `DndWindowRuleTest`, `SuppressionRuleTest`, `DeduplicationRuleTest`, `CreditCheckRuleTest`.

**Interfaces:**
- Produces: `enum Action {ALLOW, SKIP, DELAY, REJECT, DISCARD}`; `record RuleDecision(Action action, String reason, Instant delayUntil)` with `allow()`, `skip(String)`, `delay(Instant,String)`, `reject(String)`, `discard(String)`; `record RuleContext(Channel channel, RecipientId recipientId, ZoneId recipientZone, boolean transactional, String contentHash, TenantId tenantId, CampaignId campaignId, Instant now)`; `interface Rule { RuleDecision evaluate(RuleContext c); }`; `RuleEngine(List<Rule> orderedRules)` → first non-ALLOW wins; `SuppressionLookup.isSuppressed(TenantId, RecipientId, Channel)`; `RecentSendLookup.sentWithin(TenantId, RecipientId, Channel, String contentHash, Duration window, Instant now)`; `CreditCheckRule.check(Tenant plan usage, int newMessages)` returning `RuleDecision` (reject reasons `CAMPAIGN_QUOTA_EXCEEDED` / `MESSAGE_QUOTA_EXCEEDED`).

- [ ] **Step 1: Tests (DND, zone `Asia/Kuala_Lumpur` unless noted):** 21:59:59 → ALLOW; 22:00:00 → DELAY until next 08:00 local; 07:59:59 → DELAY until 08:00 same day; 08:00:00 → ALLOW; EMAIL at 23:00 → ALLOW; SMS at 23:00 with `transactional=true` → ALLOW; `America/New_York` across the DST changeover day still delays to 08:00 local. Suppression: suppressed in global (tenant null) or tenant list → SKIP; suppressed for SMS only → EMAIL ALLOW. Dedup: same hash sent 4m59s ago → DISCARD, 5m01s ago → ALLOW. Credit: used 9/10 campaigns → ALLOW, 10/10 → REJECT; used+new messages > limit → REJECT. Engine: ordering suppression → dedup → DND → first non-allow wins.
- [ ] **Step 2: Run** `-Dtest='*RuleTest,RuleEngineTest'` → FAIL. **Step 3: Implement** (DND uses `ZonedDateTime` arithmetic, never fixed offsets). **Step 4: Run** → PASS. **Step 5: Commit** `feat(rules): rule engine with suppression, dnd, dedup, credit check`.

### Task 5: Per-channel rate limiter and retry/breaker configuration

**Files:** Create `delivery/ratelimit/{ChannelRateLimiter,Bucket4jChannelRateLimiter}.java`, `delivery/provider/ProviderCircuitBreakers.java`; Test: `Bucket4jChannelRateLimiterTest`.

**Interfaces:**
- Produces: `interface ChannelRateLimiter { boolean tryAcquire(Channel c, Duration maxWait); }`; `Bucket4jChannelRateLimiter(Map<Channel,Integer> perMinute, TimeMeter clock)` with greedy refill 100 tokens/min; `ProviderCircuitBreakers.forChannel(Channel)` returning a Resilience4j `CircuitBreaker` (50 % failure over 20 calls, open 30 s, half-open 5).

- [ ] **Step 1: Tests with a controllable `TimeMeter`:** first 100 `tryAcquire(EMAIL, ZERO)` are true, 101st false; advancing 60 s allows 100 more; channels independent (draining SMS does not affect EMAIL); `tryAcquire(.., 2s)` blocks and then succeeds once refill occurs (use a fake blocking strategy, no real sleep).
- [ ] **Step 2-4: run fail → implement → pass** (`-Dtest=Bucket4jChannelRateLimiterTest`). **Step 5: Commit** `feat(delivery): per-channel token bucket`.

### Task 6: Tenant security, correlation id, structured logging

**Files:** Create `shared/security/{TenantContext,ApiKeyAuthFilter,TenantRateLimitFilter}.java`, `shared/logging/{CorrelationIdFilter,MdcKeys}.java`, `src/main/resources/logback-spring.xml`, seed `dev` profile data loader `shared/security/DevSeedData.java` (tenants `acme`, `globex`, keys `acme-dev-key`, `globex-dev-key`); Test: `shared/security/TenantSecurityIT.java`, `shared/logging/MaskingLogTest.java`.

**Interfaces:**
- Produces: `TenantContext.current(): TenantId` (request-scoped, throws if absent); header `X-Api-Key` resolved via SHA-256 hash lookup in `api_key`; `X-Correlation-Id` echoed back and put in MDC; `MdcKeys` constants (`tenantId, campaignId, notificationId, retryCount, status, correlationId`); 401 `{code:"UNAUTHENTICATED"}` when key missing/invalid; `/actuator/health` and `/provider/**` (internal) excluded; API-level limit 600 req/min/tenant → 429.

- [ ] **Step 1: Tests:** no key → 401; valid acme key → 200 on `GET /campaigns`; response header `X-Correlation-Id` present and echoed when supplied; **acme key requesting a globex campaign id → 404** (written against Task 7's endpoint; keep `@Disabled` until Task 7, then enable); log line produced inside a request contains `tenantId` and `correlationId` JSON fields and never a full phone `+60123456789` when `Masker` is used.
- [ ] **Step 2-4: fail → implement → pass** (`-Dtest=TenantSecurityIT,MaskingLogTest`). **Step 5: Commit** `feat(security): api-key tenancy, correlation id, json logging`.

### Task 7: Persistence layer and Campaign API (create, list, get)

**Files:** Create `campaign/infra/{CampaignRepository,UploadStore,LocalUploadStore}.java`, `campaign/app/{CampaignService,CreateCampaignCommand}.java`, `campaign/api/{CampaignController,CampaignDtos}.java`, `campaign/streaming/CsvStreamScanner.java`; Test: `campaign/api/CampaignApiIT.java`, `campaign/streaming/CsvStreamScannerTest.java`.

**Interfaces:**
- Consumes: Task 3 entities, Task 4 `CreditCheckRule`, Task 6 `TenantContext`.
- Produces: `CsvStreamScanner.scan(InputStream in, OutputStream copyTo): ScanResult(int rowCount, List<String[]> firstRows(max 5))`, validating the header is exactly `recipientId,email,phone[,timezone]` (BOM-tolerant, case-insensitive). `UploadStore.save(CampaignId, InputStream): StoredUpload`; `StoredUpload.open(): InputStream`. `POST /campaigns` (multipart: `metadata` JSON `{tenantId,name,channel,template,scheduleAt?,transactional?}`, `file`) → `202 {id,status}`; `GET /campaigns?status=&channel=&q=&page=&size=` → paged; `GET /campaigns/{id}` → counters + `errorBreakdown` + `retryQueueSize`. Header `Idempotency-Key` returns the original campaign on repeat. Errors: 400 invalid CSV, 403 body `tenantId` ≠ key's tenant, 422 `QUOTA_EXCEEDED`.

- [ ] **Step 1: Tests:** header-only CSV → 422/400 `EMPTY_CSV`; BOM + CRLF + `"Doe, Jane"` quoted field parses with correct `rowCount`; wrong header → 400; 5 000-row CSV uploaded under `-Xmx64m` (tagged test run with that heap) still returns 202; over-quota tenant → 422 and **no campaign row written**; repeated `Idempotency-Key` → same id, one row; body `tenantId=globex` with acme key → 403; `GET /campaigns?status=RUNNING&q=promo` filters; globex campaign id with acme key → 404.
- [ ] **Step 2-4: fail → implement → pass** (`-Dtest='CampaignApiIT,CsvStreamScannerTest'`), enabling the deferred Task 6 test. **Step 5: Commit** `feat(campaign): create/list/get campaign API with streaming csv scan`.

### Task 8: Outbox, MessageBroker port and in-memory adapter

**Files:** Create `shared/events/{DomainEvent,OutboxEvent,OutboxRepository,OutboxRelay,EventTypes}.java`, `shared/messaging/{MessageBroker,Message,BrokerRejectedException,Topology}.java`, `shared/messaging/InMemoryBroker.java`; Test: `shared/events/OutboxRelayIT.java`, `shared/messaging/InMemoryBrokerTest.java`.

**Interfaces:**
- Produces: `record Message(String id, String type, String payloadJson, Map<String,String> headers)`; `interface MessageBroker { void publish(String routingKey, Message m); void subscribe(String queue, Consumer<Message> handler); int depth(String queue); }` throwing `BrokerRejectedException` when a bounded queue overflows; `Topology` constants `Q_INGEST="campaign.ingest"`, `Q_DELIVERY_EMAIL|SMS|PUSH="delivery.email|sms|push"`, `Q_EVENTS="events.audit"`, routing keys `campaign.created`, `delivery.{channel}`, `notification.*`; `OutboxService.append(DomainEvent)` joins the caller's transaction; `OutboxRelay.pollOnce(int batch): int` reads `published=false` rows `FOR UPDATE SKIP LOCKED`, publishes, marks published; on `BrokerRejectedException` it leaves the rows unpublished and stops the batch.
- `InMemoryBroker` supports bounded queues (`maxLength`), at-least-once redelivery test hook `redeliverLast(queue)`.

- [ ] **Step 1: Tests:** event appended in a rolled-back transaction is never published; committed event is published exactly once and marked; broker rejection leaves rows unpublished, next `pollOnce` succeeds; two concurrent `pollOnce` calls never publish the same row twice; `InMemoryBroker` rejects the publish past `maxLength` and `depth` reports correctly.
- [ ] **Step 2-4: fail → implement → pass** (`-Dtest='OutboxRelayIT,InMemoryBrokerTest'`). Wire `CampaignService` to append `CampaignCreated` in the create transaction and enable `@Scheduled` relay (200 ms, batch 500). **Step 5: Commit** `feat(shared): transactional outbox and broker port`.

### Task 9: Streaming ingest consumer

**Files:** Create `campaign/ingest/{IngestConsumer,CsvIngestor,RecipientBatchWriter}.java`; Test: `campaign/ingest/IngestIT.java`.

**Interfaces:**
- Consumes: `UploadStore`, Task 8 broker/outbox, Task 3 entities.
- Produces: `CsvIngestor.ingest(Campaign c): IngestResult(int total, int invalid)` streaming chunks of 1000 via `JdbcTemplate.batchUpdate` with `INSERT … ON CONFLICT DO NOTHING` for `recipient` and `notification_job`; invalid rows become jobs `FAILED` with reason `INVALID_RECIPIENT` (channel field missing/malformed); invalid timezone → stored null and tenant tz used later; ends by `campaign.markIngested(total)`, appending `CampaignIngested`, and `start()` when due.

- [ ] **Step 1: Tests:** 3 valid + 1 duplicate `recipientId` → 3 jobs; ingest run twice → still 3 jobs and `total_recipients=3`; SMS campaign row with empty phone → job `FAILED/INVALID_RECIPIENT` with `retry_count=0`; row with `timezone=Mars/Base` → recipient stored with null timezone, job `PENDING`; campaign with `scheduleAt` in future stays `SCHEDULED`, with `now` becomes `RUNNING`; ingest of 200 000 rows (generated stream) completes with heap `-Xmx128m`.
- [ ] **Step 2-4: fail → implement → pass** (`-Dtest=IngestIT`). **Step 5: Commit** `feat(campaign): streaming idempotent csv ingest`.

### Task 10: Provider simulator and client

**Files:** Create `provider/{ProviderController,ProviderBehavior,ProviderLogRepository}.java`, `delivery/provider/{ProviderClient,ProviderResult}.java`; Test: `provider/ProviderSimulatorIT.java`.

**Interfaces:**
- Produces: `POST /provider/{email|sms|push}/send` body `{idempotencyKey,to,content}` → `200 {providerMessageId}`, `503` on simulated failure, `429` beyond 100 req/min per channel (sliding window). `ProviderBehavior(double failureRate, int minLatencyMs, int maxLatencyMs, int ratePerMinute, RandomGenerator rnd)` with defaults (0.20, 50, 200, 100). A repeated `idempotencyKey` returns the original `200` without a second `provider_log` row. `provider_log.masked_to` stores `Masker` output only. `ProviderClient.send(Channel, String idempotencyKey, String to, String content): ProviderResult(SUCCESS | RETRYABLE_FAILURE | RATE_LIMITED)`.

- [ ] **Step 1: Tests (seeded RNG):** over 2 000 calls failure ratio within 15-25 %; latency within 50-200 ms for sampled calls; 101st call in one minute → 429 and ClientResult `RATE_LIMITED`; same key twice → one log row and identical `providerMessageId`; log row contains no raw phone/email.
- [ ] **Step 2-4: fail → implement → pass.** **Step 5: Commit** `feat(provider): simulated providers with idempotency and limits`.

### Task 11: Dispatcher, delivery worker, retry, completion, retry-failures

**Files:** Create `delivery/app/{Dispatcher,DeliveryWorker,JobProcessor,DeliveryProperties}.java`, `delivery/infra/NotificationJobRepository.java`, `campaign/app/RetryFailuresService.java`, `campaign/api` endpoint `POST /campaigns/{id}/retry-failures`; Test: `delivery/DeliveryPipelineIT.java`.

**Interfaces:**
- Consumes: Tasks 3, 4, 5, 8, 9, 10.
- Produces: `NotificationJobRepository.claimDue(Channel, int limit, Instant now, Duration lease): List<UUID>` (`FOR UPDATE SKIP LOCKED`, only RUNNING campaigns with `scheduledAt <= now`, sets `lease_until`); `NotificationJobRepository.casClaim(UUID id, Instant now, Duration lease): boolean`; `Dispatcher.dispatchOnce(Channel): int` (no-op if `broker.depth(queue) >= highWater`, default 50 batches; batch size 500); `JobProcessor.process(UUID jobId)` runs: CAS claim → rules → rate limit → provider via circuit breaker → `DeliveryAttempt` → job update + campaign counters + outbox `NotificationSent|NotificationFailed|NotificationSkipped` in **one transaction** → completion check; rate-limit timeout or open breaker calls `releaseWithoutAttempt`.

- [ ] **Step 1: Tests (in-memory broker, `ProviderBehavior` failureRate 0 unless stated, rate 1e6/min):**
  - 50-recipient EMAIL campaign → all `SENT`, campaign `COMPLETED`, `sent_count=50`, 50 `DeliveryAttempt` rows with `retry_count` 0.
  - failureRate 1.0 → each job retried with increasing `next_attempt_at`, ends `FAILED` at the 5th attempt with 5 attempt rows; campaign `FAILED` when every job failed; then set failureRate 0 and `POST /retry-failures` → jobs `SENT`, campaign `COMPLETED`, the `INVALID_RECIPIENT` jobs untouched.
  - suppressed recipient → `SKIPPED` (not `FAILED`), `skipped_count` increments, campaign still `COMPLETED`.
  - SMS at 23:00 recipient-local → job stays `PENDING` with `next_attempt_at` = 08:00 local; `transactional=true` → sent.
  - duplicate content to same recipient within 5 min across two campaigns → second `DISCARDED`.
  - **Redelivery:** the same batch message delivered twice (`redeliverLast`) → still one `DeliveryAttempt` per job and counters correct.
  - **Crash simulation:** worker fails (exception thrown after provider success, before commit) then restarts after lease expiry → exactly one `provider_log` row and job `SENT` once.
  - rate limit: limiter allowing 10 tokens → 25 jobs stay `PENDING` after released with no `retry_count` increment.
  - open breaker (force-open) → jobs released with no attempt rows, counters unchanged.
  - Logs for one processed job contain `tenantId, campaignId, notificationId, retryCount, status` and a masked recipient.
- [ ] **Step 2-4: fail → implement → pass** (`-Dtest=DeliveryPipelineIT`). **Step 5: Commit** `feat(delivery): dispatcher, worker, retries, outbox events`.

### Task 12: Suppression endpoint, metrics, actuator

**Files:** Create `delivery/api/SuppressionController.java` (`POST /suppressions` `{recipientId, channel, global?}`; global entries only for a tenant flagged `platform_admin`, otherwise 403), `shared/metrics/DeliveryMetrics.java`; Test: `SuppressionApiIT`, `MetricsIT`.

- [ ] **Step 1: Tests:** acme adds suppression → its SMS job `SKIPPED`; globex's identical recipient unaffected; non-admin `global=true` → 403; `/actuator/prometheus` exposes `notify_notifications_total{status=…}`, `notify_retry_total`, `notify_queue_depth{queue=…}`, `notify_processing_seconds`, `notify_ratelimit_wait_seconds`, and the circuit-breaker state gauge.
- [ ] **Step 2-4: fail → implement → pass. Step 5: Commit** `feat: suppression api and metrics`.

### Task 13: RabbitMQ adapter and Testcontainers tests

**Files:** Create `shared/messaging/rabbit/{RabbitMessageBroker,RabbitTopology}.java` (activated by `notify.broker=rabbit`; in-memory is default), `src/test/java/.../RabbitIT.java` (tag `docker`); modify `pom.xml` (surefire excludes tag `docker` by default, `-Pdocker` includes it).

**Interfaces:** `RabbitMessageBroker implements MessageBroker`: topic exchange `notify.events`, durable queues from `Topology`, delivery queues declared with `x-max-length=100` and `x-overflow=reject-publish`, publisher confirms (`CORRELATED`) mapped to `BrokerRejectedException` on nack, listener `prefetch=1`, manual ack after the handler returns, `depth()` via `RabbitAdmin.getQueueProperties`.

- [ ] **Step 1: `RabbitIT` (Testcontainers `rabbitmq:3.13-management` + `postgres:16`):** publish past `x-max-length` raises `BrokerRejectedException`; end-to-end 100-recipient campaign `COMPLETED`; a handler that throws is redelivered and the job is still sent once.
- [ ] **Step 2: Compile and unit-check everything else with `./mvnw -q test` (docker-tagged excluded). Expected: green.** Mark clearly "not executed in the authoring sandbox".
- [ ] **Step 3: Commit** `feat(messaging): rabbitmq adapter with bounded queues`.

### Task 14: Docker, compose, CI, local verification script

**Files:** Create `Dockerfile` (multi-stage, JRE 21 temurin, non-root, healthcheck), `docker-compose.yml` (app, postgres:16, rabbitmq:3.13-management, healthchecks, env config), `.github/workflows/ci.yml` (build, test, lint, docker build, smoke test), `scripts/verify-local.ps1`, `scripts/smoke-test.sh`, `checkstyle.xml` (+ plugin in pom, failing on violations).

- [ ] **Step 1:** `./mvnw -q -B verify` locally passes including checkstyle (fix violations).
- [ ] **Step 2:** `scripts/verify-local.ps1` runs: `./mvnw verify -Pdocker`, `docker compose up -d --build --wait`, `scripts/smoke-test.sh` (creates a 20-row campaign with the dev key, polls until `COMPLETED`), then `docker compose down`.
- [ ] **Step 3:** validate YAML syntactically in the sandbox (`python3 -c "import yaml…"`); state in README that Docker steps were not executed in the sandbox.
- [ ] **Step 4: Commit** `build: docker, compose, ci, local verification`.

### Task 15: Load test, `bench` profile, Part 4 analysis

**Files:** Create `src/main/resources/application-bench.yml` (provider rate 1e9/min, latency 0-5 ms, failure 0.2, dispatcher batch 500), `scripts/loadtest.py` (stdlib only: generate N-row CSV streamed to disk, POST, poll `GET /campaigns/{id}`, print ingest time, jobs/sec, completion time, p50/p95 of poll samples), `docs/SCALING.md`.

- [ ] **Step 1: Run** the app with `bench` + in-memory broker in the sandbox, then `python3 scripts/loadtest.py --rows 100000 --base-url http://localhost:8080 --api-key acme-dev-key`; capture the real output.
- [ ] **Step 2: Write `docs/SCALING.md`:** the 2M-recipient scenario (1 channel at 100/min ≈ 13.9 days; the real-world mitigations), back-pressure layers, measured sandbox numbers with environment stated (CPU count, in-memory broker, local Postgres), observed bottleneck, and what to run on Docker with RabbitMQ (`verify-local.ps1 -Benchmark`).
- [ ] **Step 3: Commit** `docs: scaling analysis and load test`.

### Task 16: ENGINEERING_NOTES.md, README, Part 5 Word document

**Files:** Create `ENGINEERING_NOTES.md` (the six headings of Part 0, with an honest AI-assistance section and a "verified vs. not verified" table), `README.md` (prereqs, `./mvnw` run, compose run, curl examples for each endpoint, test commands, what is/was not executed), `docs/system-design/diagram.png` (graphviz, from `docs/system-design/architecture.dot`), `docs/system-design/System_Design.docx` (python-docx: architecture diagram + Scaling for 10M/day and many tenants, Reliability for provider down / retry storms / partial outages, Data Strategy with partitioning and retention, Observability metrics list, Security).

- [ ] **Step 1:** Generate diagram and docx with a script `docs/system-design/build_docx.py`; convert docx to PDF with LibreOffice and inspect pages visually for layout.
- [ ] **Step 2:** Cross-check every claim in notes/README/docx against the code and the executed test output (numbers, endpoints, defaults).
- [ ] **Step 3: Commit** `docs: engineering notes, readme, system design`.

### Task 17: Final verification and hand-over

- [ ] **Step 1:** `./mvnw -B clean verify` fully green in the sandbox; record test counts.
- [ ] **Step 2:** Re-run `scripts/loadtest.py` once for the final numbers used in docs.
- [ ] **Step 3:** Write `CLAUDE.md` at the repo root for the user's follow-up sessions in IntelliJ: project layout, how to build and test (`mvnw.cmd` on Windows), the spec and plan paths, the verified vs. not-verified list, and the first things to run locally (`scripts/verify-local.ps1`, the `docker`-tagged tests). Never include secrets.
- [ ] **Step 4:** Copy the project into `D:\MyFiles\Fitri\Pers\Projects\notification-platform` (user-connected folder), give GitHub push instructions (the user pushes; no tokens shared in chat), and list exactly what the user must run (`verify-local.ps1`) and report back.

# Decisions and rulings made while building

Each line is a judgement call taken without asking, with what it costs if wrong. Source: the build ledger.

1. **Spring Boot 3.5.16** (a 4.x exists) — stable 3.x line, avoids migration risk. Cost: none.
2. **Phone mask is length-preserving** (`+60*******89`) — the design example had a miscount. Cost: none.
3. **Extra signatures** (`now` parameters on create/markSent, `Campaign.finish()/attachUpload`, `NotificationJob.invalid()/isRetriable()`) — needed for time-testability and the all-failed rule. Cost: none.
4. **`GET /tenants/me` added**, and the masking test replaced by an MDC-context log assertion — gives a way to test tenancy before campaigns exist; masking is unit-tested in `MaskerTest`. Rabbit health indicator is off unless `RABBIT_HEALTH=true`.
5. **Surefire `-Xmx384m`** so streaming claims are testable; uploads stored as `<campaignId>.csv` in `notify.upload-dir`. Cost: none.
6. **`JobIntake` port implemented by `delivery`**; PUSH recipients addressed by `recipientId`; `Campaign.reconcileCounters` (job table is the source of truth on re-ingest).
7. **`claimDue` resets PROCESSING→PENDING and bumps `version`** — one lease column serves dispatcher and worker; the bump fences a slow old worker. Cost if wrong: a stale worker's late save is rejected and the job is retried once more (idempotent via provider key).
8. **Campaign counters/completion behind the `CampaignOutcomes` port**, later changed to per-batch updates plus `CampaignCompletionSweeper`. Counters may lag after a worker crash until the campaign finishes (then repaired exactly).
9. **Campaign status FAILED only when all jobs failed** (corrects an earlier ruling that any failed job fails the campaign). `retry-failures` reopens it.
10. **Surefire runs `**/*IT.java`** (suite ≈ 3 min); **test Hikari pool capped at 6** (cached contexts exhausted Postgres' 100 connections).
11. **`DeliveryMetrics` pre-registers counters** (alert rules need the series before the first event); it lives in `delivery/app`, not `shared/metrics`, because it reads delivery state and breakers.
12. **Hand-over by zip** — the cloud session could not reach the user's D: folder.
13. **RabbitMQ failure policy**: requeue once, then dead-letter to `<queue>.dlq` (classic queues expose only the redelivered flag). A poison message sits in the DLQ until someone looks; dead-lettered delivery batches are recovered by lease expiry. `RabbitIT` tests this on purpose-declared queues plus a 100-recipient end-to-end run.
14. **Dockerfile uses `jarmode tools extract`** (no layers) — slightly less layer reuse, simpler and verified locally. **`scripts/smoke-test.ps1`** added so Windows needs no bash. **`finalName`=`notification-platform`** for a stable jar name.
15. **Circuit breaker 100-call window / 50 minimum / 50%** instead of the design's 20 — statistical noise at 20% provider failures tripped it. Cost: a real outage is detected after 50 calls, not 20.
16. **Word document built with docx-js**, two diagrams (portrait overview + landscape numbered detail) — a single wide diagram was unreadable at page width.
17. **AI-assistance section states plainly that almost everything was AI-generated** and which decisions were the user's. The submitter must review it so it reflects their real involvement.

## Deferred minors (deliberately not done)
- Two `ProviderCircuitBreakersTest` classes in different packages (`delivery.provider`, `delivery.ratelimit`) — rename one.
- `campaign.app` imports `delivery.domain.JobStatus` — a small context leak; move the enum or expose strings via `CampaignJobStats`.
- Rate limiter is in-memory, i.e. per instance; real multi-instance needs a shared limiter (Redis/DB). Documented in SCALING.md.
- Uploads are stored on local disk; production would use object storage. No retention/cleanup job for uploads or old jobs.
- The earlier "72 tests" figure referred to unit tests only; the full suite is 143.

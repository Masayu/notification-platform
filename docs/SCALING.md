# Scaling, bottlenecks and load test (Part 4)

This document answers: *what happens when one tenant uploads 2 million recipients, where does the system
bottleneck, and what did we measure?* Everything marked **measured** was run in the authoring sandbox and the
raw output is reproduced below. Everything marked **not measured** is reasoning, and says so.

## 1. The 2M-recipient scenario, honestly

The provider accepts **100 requests per minute per channel**. That is a hard external limit, and it dominates
everything else:

| Recipients on one channel | Time at 100/min |
|---|---|
| 10,000 | 1 h 40 min |
| 100,000 | 16 h 40 min |
| 2,000,000 | **13.9 days** (2,000,000 / 100 per minute = 20,000 min) |

No amount of engineering inside this service makes 2M messages on one channel finish faster than that. What the
service can and does guarantee is that **it never makes the situation worse and never loses work**:

* it never exceeds the provider limit (a token bucket per channel, 100/min), so no request is wasted on a 429;
* it holds the 2M rows in PostgreSQL, not in memory or a queue, so the backlog costs disk, not RAM;
* it stays responsive for other tenants meanwhile (the dispatcher shares each pass round-robin over RUNNING
  campaigns, and the API has its own per-tenant request limit);
* a campaign's progress, retries and failures are queryable at any time (`GET /campaigns/{id}`).

What a real deployment would do about the 13.9 days (none of this is implemented; it is a product/commercial
decision, not code): negotiate a higher limit, use several provider accounts or sender pools and shard campaigns
across them (the `ChannelRateLimiter` is already per channel and would become per account), split a campaign across
channels the recipient accepts, and show the tenant an ETA computed from the remaining jobs and the current rate.

## 2. Back-pressure: where the system says "slow down"

Several independent layers, from the outside in. Each exists because the layer outside it can fail.

| # | Layer | Mechanism | What it protects |
|---|---|---|---|
| 1 | API | Per-tenant token bucket, 600 requests/min (`notify.api.rate-limit-per-minute`), 429 on excess | one tenant starving the API |
| 2 | Upload | CSV is streamed row by row, never held in memory | heap; a 2M-row file uses constant memory (test: 2,000,000-row scan and a 150,000-row ingest both pass under `-Xmx384m`) |
| 3 | Credit check | Tenant row locked while quota is reserved | overspending a plan under concurrent uploads |
| 4 | Dispatcher gate | Does not publish while the delivery queue holds `high-water-batches` (50) batches; skips a channel whose circuit breaker is open | unbounded queue growth; useless work against a dead provider |
| 5 | Bounded queue | RabbitMQ delivery queues: `x-max-length=100`, `x-overflow=reject-publish`, publisher confirms. A refused publish returns the leases and the jobs stay PENDING | broker memory; guarantees "queue full" is a signal, not a loss |
| 6 | Consumer | prefetch 1, manual ack, a semaphore of `parallelism` (8) concurrent jobs | the process and the provider connection pool |
| 7 | Provider | Token bucket 100/min/channel; a job that cannot get a token within 30 s is released for 5 s *without consuming a retry* | the provider's limit |
| 8 | Provider health | Circuit breaker per channel: opens at 50% failures over the last 100 calls, open 30 s, then 5 probe calls | retry storms against a provider that is down |

Because PostgreSQL is the source of truth and the queue only carries ids, every layer above can reject or restart
without losing a job: a job is either `PENDING` (waiting), `PROCESSING` with a lease (someone owns it), or terminal.

## 3. Load test

`scripts/loadtest.py` (standard library only) generates an N-row CSV on disk, uploads it as a campaign, polls the
campaign until it is `COMPLETED`/`FAILED`, and prints ingest time, delivery throughput and the p50/p95 latency of
the poll requests.

Because the real provider limit would turn any run into hours, the `bench` profile
(`application-bench.yml`) measures **the pipeline's own capacity**: an in-process simulated provider with 0-5 ms
latency, **20% failures** (so retries are exercised), no provider rate limit, our own limiter raised to match,
batch size 500, 32 delivery workers. It must never be used in production.

### Environment (measured on this machine, not on production hardware)

| | |
|---|---|
| Machine | sandbox VM, **2 vCPU**, 8 GB RAM |
| Everything on one box | the JVM (`-Xmx1g`), PostgreSQL 16 (local, `fsync=off`, default 128 MB shared buffers) **and** the load-test client |
| Broker | **in-memory** (RabbitMQ could not be run in the original sandbox, which had no Docker; the RabbitMQ adapter was later run on Windows with Docker Desktop, see [section 4](#4-what-still-needs-to-be-run-on-a-real-stack)) |
| Java | 21, virtual threads |
| Provider | in-process simulator, 20% failure, 0-5 ms |
| Workload | 100,000 recipients, one EMAIL campaign |

`fsync=off` flatters PostgreSQL writes, and sharing 2 vCPUs between the JVM, the database and the client is
pessimistic for CPU. Treat the absolute numbers as a lower-bound-ish indication of relative cost, not a capacity
claim.

### Result 1: first run, found two real defects

The first 100,000-row run did not finish in 11 minutes (23,000 jobs sent). Investigating instead of just tuning:

1. **Circuit breaker tripped on ordinary noise.** `notify_circuit_state` showed the EMAIL breaker OPEN even though
   the provider failed only 20% of calls. With a window of 20 calls, reaching 10 failures by chance is common at
   thousands of calls per minute. While open, jobs were released and re-leased every 15 s: job versions averaged 30
   and `notify_processing_seconds_count` was 957,605 for 100,000 jobs, almost all no-op claims burning database round
   trips. **Fix** (test first): window 100 calls / minimum 50 (a steady 20% rate never opens it in a 200,000-call
   simulation; a dead provider opens it within 100 calls), and the dispatcher no longer leases jobs for a channel
   whose breaker is open.
2. **Campaign row lock.** With the breaker fixed the run completed but slowly, and `pg_stat_activity` showed about
   **28 of 32 active sessions waiting on `Lock:tuple`** with 20% CPU idle: every delivered job updated the campaign's
   counter row, so all workers queued on one lock. **Fix** (test first): workers now count the outcomes of a batch and
   update the campaign **once per batch**; a `CampaignCompletionSweeper` (every 5 s) completes campaigns that have no
   outstanding job and recomputes their counters exactly from the job table, which also covers a worker that dies
   after its jobs committed but before it reported them.

### Result 2: after the fixes (measured)

```
rows                                   100000
upload_seconds                         0.3
ingest_seconds_after_upload            7.2        (13,354 rows/s end to end)
time_to_99_percent_terminal_seconds    122.5
completion_seconds_after_ingest        149.8
delivery_jobs_per_second_average       668
delivery_jobs_per_second_peak_5s       1054
final_status                           COMPLETED
sent / failed                          99971 / 29   (29 jobs failed all 5 attempts, about the expected 0.2^5)
poll_latency_ms p50 / p95              62.5 / 151.3
```

A second run on the final jar gave 674 jobs/s average, 1,049 peak, 99% terminal after 120 s, 148 s to completion, 99,968 sent / 32 failed, and poll latency p50 / p95 of 66 / 250 ms. Run-to-run variation on this shared 2-vCPU sandbox is therefore roughly ±2% on throughput and larger on poll p95, which is why the tables quote one run and not a claim of precision.

| | before the campaign-row fix | after |
|---|---|---|
| Average jobs/s | 448 | **668** |
| Peak (5 s window) | 602 | **1,054** |
| 99% terminal after | 196 s | **122 s** |
| DB sessions waiting on a lock | ~28 of 32 | none observed |
| CPU idle | ~20% | ~0% (saturated) |

"Jobs/s" counts jobs, not attempts; with 20% failures there are roughly 1.25 provider attempts per job. About 27 s
of the 150 s is the retry backoff tail (2 s, 4 s, 8 s, 16 s with jitter) for the last failing jobs.

### Observed bottleneck

After the fixes the run is **CPU-bound on a shared 2-vCPU box**: no lock waits, CPU saturated, connection pool
not exhausted. Per delivered job the service performs roughly a dozen small statements (lease, claim read and write,
context join, suppression and dedup lookups, provider log, status update, attempt row, outbox row). The next
improvements, in the order I would do them, **not implemented and not measured**:

1. Process a batch's reads and writes with JDBC batching (one round trip for the 500 claim reads and one for the
   500 status updates instead of ~12 each).
2. Cache suppression and recent-send lookups per batch.
3. Partition `notification_job` by campaign or month and archive terminal rows (see the system design document).
4. Run several service instances: leases and `FOR UPDATE SKIP LOCKED` already make this safe; the sweeper and the
   scheduled starter are idempotent.

### Extrapolation (not measured)

At the measured 668 jobs/s, 2,000,000 jobs would take roughly 50 minutes of pipeline time on this box if the
provider were unlimited; ingest at 13k rows/s would take about 2.5 minutes. In reality the provider limit of
100/min is the bottleneck by a factor of roughly 400 (668 jobs/s is about 40,000 per minute; section 1), so this headroom is what makes the service
safe to share between many tenants, not what makes any one campaign faster.

## 4. What still needs to be run on a real stack

The RabbitMQ adapter, the Docker image and `docker compose` could not run in the authoring sandbox (no Docker); they
were run and pass on Windows 11 with Docker Desktop on 27 Nov 2026 (`scripts/verify-local.ps1`, 146 tests; two bugs
found and fixed, see `ENGINEERING_NOTES.md` section 6). **Still not executed:** the benchmark over RabbitMQ with the
broker on a separate process (`scripts/verify-local.ps1 -Benchmark`, a 200,000-row run). Expect lower throughput than the in-memory numbers above
because every batch crosses the broker and waits for publisher confirms; the number to compare is jobs/s, and the
bottleneck to look for is again `Lock:tuple` waits and CPU, not the broker.

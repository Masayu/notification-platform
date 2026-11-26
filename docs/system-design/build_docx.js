// Builds System_Design.docx (Part 5). Run: node docs/system-design/build_docx.js
const fs = require("fs");
const path = require("path");
const {
  Document, Packer, Paragraph, TextRun, Table, TableRow, TableCell, ImageRun, Header, Footer,
  AlignmentType, LevelFormat, HeadingLevel, BorderStyle, WidthType, ShadingType, PageNumber,
  PageOrientation, PageBreak,
} = require("docx");

const dir = __dirname;
const FONT = "Arial";
const A4 = { width: 11906, height: 16838 };
const MARGIN = 1134; // 0.79 in
const CONTENT_W = A4.width - 2 * MARGIN; // 9638

// **bold** and `code` markup inside a string.
function runs(text, base = {}) {
  const out = [];
  const re = /(\*\*[^*]+\*\*|\*[^*]+\*|`[^`]+`)/g;
  let last = 0, m;
  while ((m = re.exec(text)) !== null) {
    if (m.index > last) out.push(new TextRun({ text: text.slice(last, m.index), font: FONT, ...base }));
    const tok = m[0];
    if (tok.startsWith("**")) out.push(new TextRun({ text: tok.slice(2, -2), bold: true, font: FONT, ...base }));
    else if (tok.startsWith("*")) out.push(new TextRun({ text: tok.slice(1, -1), italics: true, font: FONT, ...base }));
    else out.push(new TextRun({ text: tok.slice(1, -1), font: "Consolas", size: (base.size || 21) - 1, ...base }));
    last = m.index + tok.length;
  }
  if (last < text.length) out.push(new TextRun({ text: text.slice(last), font: FONT, ...base }));
  return out;
}
const P = (text, opts = {}) => new Paragraph({ spacing: { after: 120, line: 276 }, ...opts, children: runs(text) });
const H1 = (t) => new Paragraph({ heading: HeadingLevel.HEADING_1, children: [new TextRun({ text: t, font: FONT })] });
const H2 = (t) => new Paragraph({ heading: HeadingLevel.HEADING_2, children: [new TextRun({ text: t, font: FONT })] });
const B = (text, level = 0) => new Paragraph({
  numbering: { reference: "bullets", level }, spacing: { after: 80, line: 270 }, children: runs(text),
});

const border = { style: BorderStyle.SINGLE, size: 4, color: "BFBFBF" };
const borders = { top: border, bottom: border, left: border, right: border };
function table(widths, header, rows) {
  const total = widths.reduce((a, b) => a + b, 0);
  const cell = (text, w, isHeader) => new TableCell({
    width: { size: w, type: WidthType.DXA }, borders,
    shading: isHeader ? { fill: "DCE6F2", type: ShadingType.CLEAR, color: "auto" } : undefined,
    margins: { top: 70, bottom: 70, left: 100, right: 100 },
    children: String(text).split("\n").map((line) => new Paragraph({
      spacing: { after: 20 }, children: runs(line, { size: 18, bold: isHeader }),
    })),
  });
  return new Table({
    width: { size: total, type: WidthType.DXA }, columnWidths: widths,
    rows: [
      new TableRow({ tableHeader: true, children: header.map((h, i) => cell(h, widths[i], true)) }),
      ...rows.map((r) => new TableRow({ cantSplit: true, children: r.map((c, i) => cell(c, widths[i], false)) })),
    ],
  });
}
const gap = () => new Paragraph({ spacing: { after: 80 }, children: [] });

function figure(file, widthIn, caption, naturalPxW, naturalPxH) {
  const w = Math.round(widthIn * 96);
  const h = Math.round(w * naturalPxH / naturalPxW);
  return [
    new Paragraph({ alignment: AlignmentType.CENTER, spacing: { before: 80, after: 60 }, keepNext: true,
      children: [new ImageRun({ type: "png", data: fs.readFileSync(path.join(dir, file)),
        transformation: { width: w, height: h },
        altText: { title: caption, description: caption, name: file } })] }),
    new Paragraph({ alignment: AlignmentType.CENTER, spacing: { after: 160 },
      children: [new TextRun({ text: caption, italics: true, size: 18, font: FONT, color: "595959" })] }),
  ];
}

// ---------------------------------------------------------------- content
const c1 = [
  new Paragraph({ spacing: { after: 60 }, children: [new TextRun({ text: "Notification & Campaign Platform", bold: true, size: 44, font: FONT, color: "1F3864" })] }),
  new Paragraph({ spacing: { after: 200 }, border: { bottom: { style: BorderStyle.SINGLE, size: 8, color: "2F5597", space: 4 } },
    children: [new TextRun({ text: "System design (Part 5): scaling, reliability, data, observability, security", size: 26, font: FONT, color: "404040" })] }),

  H1("1. Summary and status"),
  P("The service sends large notification campaigns to unreliable, rate-limited providers on behalf of many tenants. " +
    "PostgreSQL is the system of record and a transactional outbox publishes events; RabbitMQ carries only batches of job ids; " +
    "stateless workers claim jobs with a lease and an optimistic-lock compare-and-set, call providers with an idempotency key, " +
    "and are guarded by a per-channel token-bucket rate limiter and circuit breaker."),
  P("This document describes the architecture as built and the changes needed to reach 10 million notifications per day. " +
    "To keep it honest, each capability below is marked **Built** (in the repository and covered by an automated test or a measured run) " +
    "or **Designed** (reasoned about here, not implemented)."),
  table([2900, 1100, 5638], ["Capability", "Status", "Evidence or gap"], [
    ["Streaming CSV ingest, constant memory", "Built", "2,000,000-row scan and 150,000-row ingest tests under a 384 MB heap"],
    ["Idempotent delivery (no duplicate sends, crash-safe)", "Built", "Unique job key, lease + version claim, provider idempotency key; crash-recovery test"],
    ["Retry with exponential backoff, retry-failures endpoint", "Built", "2 s doubling, cap 5 min, jitter, 5 attempts; tested end to end"],
    ["Rate limit 100/min/channel, circuit breaker, back-pressure", "Built", "Bucket4j, Resilience4j, dispatcher gate, bounded queues; load-tested"],
    ["Tenant isolation, API key auth, per-tenant API limit", "Built", "Security integration tests"],
    ["Metrics, JSON logs with PII masking", "Built", "Prometheus endpoint test, log assertion test"],
    ["RabbitMQ adapter, Docker image, compose", "Built, not run", "Compiled; could not be executed where this was written (no Docker). `scripts/verify-local.ps1` runs them"],
    ["Shared (cross-instance) rate limiter", "Designed", "Today the bucket is in memory: run one delivery instance"],
    ["Partitioning, retention, archival, read replicas", "Designed", "Section 5"],
    ["Gateway/WAF, key rotation, Postgres RLS, tracing, dashboards, alerts", "Designed", "Sections 6 and 7"],
  ]),
  gap(),

  new Paragraph({ children: [new PageBreak()] }),
  H1("2. Architecture"),
  P("Figure 1 shows the main flow. A campaign request is accepted with HTTP 202 after one database transaction that stores the " +
    "campaign and an outbox event; everything else is asynchronous. Figure 2 (next page) numbers every step."),
  ...figure("overview.png", 5.9, "Figure 1. Logical architecture (as built)", 2804, 2382),
  P("**Two bounded contexts in one deployable.** The *Campaign* context owns the campaign lifecycle, ingest and quota; the " +
    "*Delivery* context owns rules, rate limiting, providers, retries and notification state. They communicate through ports and domain " +
    "events only, so the seam is where a split into services would happen if ever needed."),
  P("**Why the queue carries ids, not messages.** The job row in PostgreSQL is the truth. A lost, duplicated or rejected queue message " +
    "can never lose or double-send a notification: the job is either waiting, leased by one worker, or terminal."),
];

const c2 = [
  H1("3. Scaling"),
  H2("3.1 Supporting 10 million notifications per day"),
  table([3000, 6638], ["Quantity", "Value and reasoning"], [
    ["Average rate", "10,000,000 / 86,400 s = about **116 notifications/s**"],
    ["Planning peak (assumption)", "5x the average, about **580/s**, because campaigns launch in bursts"],
    ["Measured pipeline capacity", "**668 jobs/s average, 1,054/s peak** for one instance on a 2-vCPU sandbox shared with PostgreSQL and the load generator (in-memory broker, 20% simulated failures; see `docs/SCALING.md`). Not a production number, but it shows one small instance already exceeds the average and that the planning peak needs several instances plus headroom for failover"],
    ["Database statements", "about 12 small statements per delivered job: roughly 1,400/s on average, 7,000/s at the planning peak. A single well-provisioned PostgreSQL primary can serve this; JDBC batching (not yet built) would cut it several-fold"],
    ["Provider limit (the real ceiling)", "The brief's provider allows 100 requests/min per channel = 144,000 per day. 10M/day therefore needs at least 10,000,000 / 144,000 = **about 70 channel-accounts** at perfect utilisation, about 140 with 2x headroom. Real providers allow far more per account; the principle (capacity is provider-bound and must be sharded across accounts) holds either way"],
  ]),
  gap(),
  P("**How the service scales out.**"),
  B("**API tier:** stateless; add instances behind a load balancer. Uploads are streamed (constant memory), so instance size does not depend on campaign size."),
  B("**Delivery tier:** workers are stateless. Leases, `FOR UPDATE SKIP LOCKED` and the optimistic-lock claim make extra instances safe. Scale on queue depth and on `notify_ratelimit_wait_seconds`."),
  B("**The rate limiter is the one component that must change.** It is an in-memory token bucket, so two instances would each allow 100/min. Two designs, in order of preference: (1) partition provider accounts across queues so that each (channel, account) has exactly one consuming instance and the bucket stays local; (2) a shared bucket (Bucket4j over Redis or PostgreSQL). Both keep the dispatcher's back-pressure gate."),
  B("**Provider sharding:** route a campaign's jobs to a provider account chosen by hash of tenant and channel, each with its own limiter and breaker, so one saturated account does not block others."),
  B("**PostgreSQL:** vertical scale first, connection pooling (PgBouncer), then partitioning and read replicas (section 5). When one primary is no longer enough, split tenants into independent \"cells\" (each its own database and queues) behind the same API."),
  H2("3.2 Many tenants sending at the same time"),
  table([3100, 1100, 5438], ["Mechanism", "Status", "Effect"], [
    ["Per-tenant API rate limit (600 req/min)", "Built", "One tenant cannot starve the API"],
    ["Round-robin sharing of each dispatch pass across RUNNING campaigns", "Built", "A 2M-row campaign does not delay a 1,000-row one"],
    ["Plan quotas checked at creation (campaigns and messages), tenant row locked", "Built", "No overspend under concurrent uploads"],
    ["Weighted fair queuing by plan tier", "Designed", "Premium tenants get a larger share of each pass"],
    ["Priority lane for transactional messages (OTP)", "Designed", "A separate high-priority queue and token reservation so OTPs never wait behind a marketing blast"],
    ["Per-tenant concurrency cap", "Designed", "Hard limit on in-flight jobs per tenant"],
  ]),
  gap(),

  H1("4. Reliability"),
  H2("4.1 Providers are down"),
  P("The circuit breaker for the channel opens when at least half of the last 100 calls failed (judged after 50 calls) and stays open for " +
    "30 s, then lets 5 probe calls through. While it is open the dispatcher **stops leasing jobs for that channel** and any job already in " +
    "flight is released **without consuming a retry**, so a long outage does not exhaust the 5 attempts of every job. Jobs stay PENDING in " +
    "the database, campaigns stay RUNNING, and delivery resumes by itself when the probes succeed. Other channels are unaffected because " +
    "breakers, limiters and queues are per channel. *Designed addition:* a secondary provider per channel, selected by the same health signal."),
  P("*A finding from the load test, worth recording:* with a 20-call window, an ordinary 20% failure rate tripped the breaker by chance " +
    "and the released jobs were re-leased every 15 s, wasting the database. The window is now 100 calls and the dispatcher skips open channels."),
  H2("4.2 Retry storms"),
  B("Backoff is exponential (2 s, 4 s, 8 s, 16 s, capped at 5 min) with +/-20% jitter, and at most 5 attempts, so retries spread out instead of arriving together."),
  B("Retries re-enter through the same dispatcher, rate limiter and breaker as first attempts. There is no separate retry path that could bypass back-pressure."),
  B("When a breaker closes after an outage the backlog is released at the dispatcher's pace (bounded by the high-water mark and the 100/min bucket), not all at once."),
  B("`POST /campaigns/{id}/retry-failures` is an explicit, tenant-scoped operator action, never automatic, and idempotent."),
  H2("4.3 Partial outages"),
  table([2600, 4200, 2838], ["Failure", "Behaviour", "Status"], [
    ["Worker or instance crashes mid-send", "Job stays PROCESSING with a lease; after expiry the dispatcher re-leases it. The provider returns the original result for the same idempotency key, so no second send", "Built, tested"],
    ["Broker unavailable or queue full", "Publish is refused, leases are returned, jobs stay PENDING. Outbox events accumulate in PostgreSQL and are relayed on recovery. Nothing is lost", "Built, tested in memory; RabbitMQ variant written, not run"],
    ["Worker dies after jobs commit, before updating campaign counters", "A sweeper completes campaigns with no outstanding jobs and recomputes their counters exactly", "Built, tested"],
    ["One provider channel degraded", "Its breaker and queue isolate it; other channels continue", "Built"],
    ["PostgreSQL primary fails", "Promote a synchronous replica. In-flight transactions roll back; leases expire and jobs are re-offered; idempotency keys prevent duplicates", "Designed (not tested)"],
    ["Availability zone lost", "Run API, workers and broker nodes across 3 zones; quorum queues; database with a replica in another zone", "Designed"],
    ["Slow database", "Bounded connection pool and statement timeouts turn saturation into back-pressure instead of unbounded queues", "Partly built (pool); timeouts designed"],
  ]),
  gap(),
];

const c3 = [
  H1("5. Data strategy"),
  H2("5.1 Volume (estimate, not measured)"),
  P("Assuming about 0.5 KB per notification across the job row, its attempts, the outbox events and indexes, 10M/day is about **5 GB/day**, " +
    "or roughly **150 GB for 30 days** of hot data. The hot tables are `notification_job` (updated several times per job), " +
    "`delivery_attempt` and `outbox_event` (insert-heavy, short-lived)."),
  H2("5.2 DB scaling approach"),
  B("Vertical scale and fast storage first; PgBouncer in transaction mode in front of the pool."),
  B("Read replicas for `GET /campaigns`, dashboards and reporting; the write path never reads from a replica."),
  B("Lower `fillfactor` (about 80) on `notification_job` so frequent status updates stay HOT; tune autovacuum aggressively on hot tables."),
  B("Already built: indexes on tenant and status (`campaign (tenant_id, status)`, `notification_job (tenant_id, campaign_id, status)`), partial indexes for runnable campaigns, dispatchable jobs and unpublished outbox events, composite tenant foreign keys, check constraints, Flyway migrations."),
  B("Beyond one primary: cell-based sharding by tenant (section 3.1)."),
  H2("5.3 Partitioning"),
  table([2600, 3400, 3638], ["Table", "Partitioning", "Reason"], [
    ["`outbox_event`", "Range by day on `created_at`", "Published rows are dropped by detaching a partition; no mass DELETE or bloat"],
    ["`delivery_attempt`", "Range by week on `created_at`", "Append-only; old weeks archived and dropped"],
    ["`notification_job`", "Range by month on a copied `campaign_created_at`, optionally hash sub-partitioned by `tenant_id`", "Unique and primary keys on a partitioned table must contain the partition key. `campaign_created_at` is fixed per campaign, so `(tenant_id, campaign_id, recipient_id, campaign_created_at)` still guarantees one job per recipient"],
    ["`provider_log`", "Range by week", "Short retention"],
  ]),
  gap(),
  H2("5.4 Retention"),
  table([3000, 2200, 4438], ["Data", "Keep", "Then"], [
    ["Outbox events (published)", "7 days", "Drop partition"],
    ["Provider log (idempotency records)", "30 days (longer than any retry window)", "Drop partition"],
    ["Delivery attempts", "90 days", "Archive to object storage (Parquet), drop partition"],
    ["Terminal notification jobs", "90 days", "Archive, drop partition. Campaign summary and counters stay"],
    ["Recipients (PII)", "Per tenant policy", "Delete or anonymise after retention and on an erasure request, by `recipient_id`"],
    ["Suppression list", "Indefinitely", "Compliance requires opt-outs to outlive campaigns"],
  ]),
  P("None of the partitioning or retention above is implemented; the schema, keys and indexes were designed so that it can be introduced " +
    "with Flyway migrations without changing the application."),

  H1("6. Observability"),
  P("All metrics below are exposed at `/actuator/prometheus` and are covered by an integration test. Counters are pre-registered at zero so " +
    "alert rules have a series before the first event."),
  table([2000, 3600, 4038], ["Need", "Metric (labels)", "Use"], [
    ["Throughput", "`notify_notifications_total` (channel, status)", "rate() of SENT per channel"],
    ["Failure rate", "same counter, status FAILED, SKIPPED, DISCARDED", "FAILED / (SENT + FAILED) over 5 minutes"],
    ["Retry rate", "`notify_retry_total` (channel)", "Rising retry rate is the earliest sign of a degraded provider"],
    ["Queue backlog", "`notify_queue_depth` (queue)", "Compared with the high-water mark (50 batches)"],
    ["Processing latency", "`notify_processing_seconds` (channel), `notify_ratelimit_wait_seconds`", "p95 per job; time spent waiting for a token"],
    ["Provider health", "`notify_circuit_state` (channel; 0 closed, 1 open, 2 half-open)", "Open breaker = provider incident"],
    ["Event flow", "`notify_events_total` (type)", "Audit trail volume by event type"],
  ]),
  gap(),
  B("**Logs:** JSON, one object per line, with `tenantId`, `campaignId`, `notificationId`, `retryCount`, `status`, `correlationId` and a masked `recipient`. The `X-Correlation-Id` header is accepted or generated and echoed."),
  B("**Designed additions:** dashboards (throughput, failure and retry rate per channel, backlog, p95 latency, breaker state); alerts such as failure rate over 30% for 10 minutes, breaker open for over 5 minutes, queue above 80% of the high-water mark for 10 minutes, PENDING jobs but no SENT for 10 minutes; a pending-jobs-by-tenant gauge; OpenTelemetry tracing across API, broker and workers."),

  H1("7. Security"),
  H2("7.1 Tenant isolation"),
  B("**Built:** the tenant is derived only from the API key (stored as a SHA-256 hash) and put in a request-scoped context; a `tenantId` in the request that disagrees is rejected with 403. Every repository lookup takes the tenant, so another tenant's campaign is simply \"not found\" (404)."),
  B("**Built:** composite foreign keys `(tenant_id, id)` and tenant-scoped unique constraints make it impossible for a job to reference another tenant's campaign, even through a bug. Suppression entries are per tenant; global entries need the platform-admin flag."),
  B("**Designed:** PostgreSQL row-level security as defence in depth; per-tenant encryption keys; dedicated cells for regulated tenants."),
  H2("7.2 API protection"),
  B("**Built:** per-tenant token-bucket rate limit (429 on excess), request validation, consistent JSON error bodies, upload streaming, non-root container image, no secrets in the repository (credentials in compose are throw-away local values)."),
  B("**Built:** PII masking: phone numbers and emails are masked before reaching a log line, and message bodies are never logged."),
  B("**Designed:** TLS and WAF at an API gateway; key rotation, expiry and scopes; mTLS between services; secrets in a secrets manager; a production profile that refuses to start with the demo API keys enabled (they are on by default for local use); upload size limit tuned from the current 2 GB; audit log of administrative actions; dependency and image scanning in CI."),

  H1("8. Assumptions and limits of this document"),
  B("The 5x peak factor, 0.5 KB per notification and the 70 to 140 provider accounts are planning assumptions, not measurements."),
  B("The only measured numbers are the 100,000-recipient sandbox run (2 vCPU, in-memory broker, PostgreSQL on the same machine) in `docs/SCALING.md`."),
  B("RabbitMQ, Docker and Compose parts were written but not executed in the authoring environment; `scripts/verify-local.ps1` executes them."),
];

// ---------------------------------------------------------------- document
const heading = (size, before) => ({ run: { font: FONT, size, bold: true, color: "1F3864" }, paragraph: { spacing: { before, after: 120 }, keepNext: true } });
const doc = new Document({
  creator: "Notification Platform",
  title: "System Design",
  styles: {
    default: { document: { run: { font: FONT, size: 21 } } },
    paragraphStyles: [
      { id: "Heading1", name: "Heading 1", basedOn: "Normal", next: "Normal", quickFormat: true, ...heading(30, 320), paragraph: { spacing: { before: 320, after: 120 }, keepNext: true, outlineLevel: 0 } },
      { id: "Heading2", name: "Heading 2", basedOn: "Normal", next: "Normal", quickFormat: true, ...heading(24, 200), run: { font: FONT, size: 24, bold: true, color: "2F5597" }, paragraph: { spacing: { before: 200, after: 100 }, keepNext: true, outlineLevel: 1 } },
    ],
  },
  numbering: { config: [{ reference: "bullets", levels: [
    { level: 0, format: LevelFormat.BULLET, text: "•", alignment: AlignmentType.LEFT, style: { paragraph: { indent: { left: 540, hanging: 270 } } } },
    { level: 1, format: LevelFormat.BULLET, text: "–", alignment: AlignmentType.LEFT, style: { paragraph: { indent: { left: 1000, hanging: 270 } } } },
  ] }] },
  sections: [
    {
      properties: { page: { size: A4, margin: { top: MARGIN, bottom: MARGIN, left: MARGIN, right: MARGIN } } },
      headers: { default: new Header({ children: [new Paragraph({ alignment: AlignmentType.RIGHT, children: [new TextRun({ text: "Notification & Campaign Platform: System Design", size: 16, color: "7F7F7F", font: FONT })] })] }) },
      footers: { default: new Footer({ children: [new Paragraph({ alignment: AlignmentType.CENTER, children: [new TextRun({ text: "Page ", size: 16, font: FONT, color: "7F7F7F" }), new TextRun({ children: [PageNumber.CURRENT], size: 16, font: FONT, color: "7F7F7F" })] })] }) },
      children: c1,
    },
    {
      // Landscape page for the detailed, numbered diagram. docx-js swaps width/height itself.
      properties: { page: { size: { ...A4, orientation: PageOrientation.LANDSCAPE }, margin: { top: 900, bottom: 900, left: 700, right: 700 } } },
      headers: { default: new Header({ children: [new Paragraph({ alignment: AlignmentType.RIGHT, children: [new TextRun({ text: "Notification & Campaign Platform: System Design", size: 16, color: "7F7F7F", font: FONT })] })] }) },
      footers: { default: new Footer({ children: [new Paragraph({ alignment: AlignmentType.CENTER, children: [new TextRun({ text: "Page ", size: 16, font: FONT, color: "7F7F7F" }), new TextRun({ children: [PageNumber.CURRENT], size: 16, font: FONT, color: "7F7F7F" })] })] }) },
      children: [
        new Paragraph({ spacing: { after: 80 }, children: [new TextRun({ text: "Figure 2. Component and flow detail (as built; dashed yellow boxes are production additions)", bold: true, size: 22, font: FONT })] }),
        ...figure("diagram.png", 10.9, "Numbered flow: 1-6 campaign creation and ingest, 7-12 delivery. Source: docs/system-design/architecture.dot", 3599, 1517),
      ],
    },
    {
      properties: { page: { size: A4, margin: { top: MARGIN, bottom: MARGIN, left: MARGIN, right: MARGIN } } },
      headers: { default: new Header({ children: [new Paragraph({ alignment: AlignmentType.RIGHT, children: [new TextRun({ text: "Notification & Campaign Platform: System Design", size: 16, color: "7F7F7F", font: FONT })] })] }) },
      footers: { default: new Footer({ children: [new Paragraph({ alignment: AlignmentType.CENTER, children: [new TextRun({ text: "Page ", size: 16, font: FONT, color: "7F7F7F" }), new TextRun({ children: [PageNumber.CURRENT], size: 16, font: FONT, color: "7F7F7F" })] })] }) },
      children: [...c2, ...c3],
    },
  ],
});

Packer.toBuffer(doc).then((buf) => {
  const out = path.join(dir, "System_Design.docx");
  fs.writeFileSync(out, buf);
  console.log("wrote", out, buf.length, "bytes");
});

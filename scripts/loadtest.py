#!/usr/bin/env python3
"""Load test for the notification service (standard library only).

Generates an N-row CSV on disk (streamed, never held in memory), uploads it as a campaign, then polls the
campaign until every job is terminal. Prints ingest time, delivery throughput, completion time and the
p50/p95 of the poll request latency.

  python scripts/loadtest.py --rows 100000 --base-url http://localhost:8080 --api-key acme-dev-key
"""
import argparse
import http.client
import json
import os
import statistics
import sys
import tempfile
import time
import urllib.parse
import uuid


def generate_csv(path, rows):
    with open(path, "w", encoding="ascii", newline="") as f:
        f.write("recipientId,email,phone\n")
        for i in range(1, rows + 1):
            f.write(f"r{i},user{i}@example.com,+6012{i % 10000000:07d}\n")


def connect(base_url):
    u = urllib.parse.urlparse(base_url)
    cls = http.client.HTTPSConnection if u.scheme == "https" else http.client.HTTPConnection
    return cls(u.hostname, u.port or (443 if u.scheme == "https" else 80), timeout=300)


def upload(base_url, api_key, csv_path, channel, tenant):
    boundary = uuid.uuid4().hex
    metadata = json.dumps({"tenantId": tenant, "name": f"loadtest {time.strftime('%H:%M:%S')}",
                           "channel": channel, "template": "Load test message"})
    head = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"metadata\"\r\n"
            f"Content-Type: application/json\r\n\r\n{metadata}\r\n"
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"recipients.csv\"\r\n"
            f"Content-Type: text/csv\r\n\r\n").encode()
    tail = f"\r\n--{boundary}--\r\n".encode()
    length = len(head) + os.path.getsize(csv_path) + len(tail)
    conn = connect(base_url)
    conn.putrequest("POST", "/campaigns")
    conn.putheader("X-Api-Key", api_key)
    conn.putheader("Idempotency-Key", f"loadtest-{uuid.uuid4()}")
    conn.putheader("Content-Type", f"multipart/form-data; boundary={boundary}")
    conn.putheader("Content-Length", str(length))
    conn.endheaders()
    conn.send(head)
    with open(csv_path, "rb") as f:
        while chunk := f.read(1 << 20):
            conn.send(chunk)
    conn.send(tail)
    resp = conn.getresponse()
    body = resp.read().decode()
    if resp.status not in (200, 201, 202):
        sys.exit(f"upload failed: HTTP {resp.status} {body}")
    return json.loads(body)["id"]


def percentile(values, p):
    ordered = sorted(values)
    return ordered[min(len(ordered) - 1, int(round(p / 100 * (len(ordered) - 1))))]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--rows", type=int, default=100_000)
    ap.add_argument("--base-url", default="http://localhost:8080")
    ap.add_argument("--api-key", default="acme-dev-key")
    ap.add_argument("--tenant", default="acme")
    ap.add_argument("--channel", default="EMAIL", choices=["EMAIL", "SMS", "PUSH"])
    ap.add_argument("--poll-interval", type=float, default=1.0)
    ap.add_argument("--timeout", type=int, default=3600)
    args = ap.parse_args()

    csv_path = os.path.join(tempfile.gettempdir(), f"loadtest-{args.rows}.csv")
    t0 = time.time()
    generate_csv(csv_path, args.rows)
    print(f"generated {args.rows} rows ({os.path.getsize(csv_path) / 1e6:.1f} MB) in {time.time() - t0:.1f}s")

    t_start = time.time()
    campaign_id = upload(args.base_url, args.api_key, csv_path, args.channel, args.tenant)
    t_uploaded = time.time()
    print(f"uploaded in {t_uploaded - t_start:.1f}s, campaign {campaign_id}")

    conn = connect(args.base_url)
    poll_latencies, samples = [], []
    t_ingested = t_p99 = t_done = None
    terminal = 0
    while time.time() - t_start < args.timeout:
        t = time.time()
        conn.request("GET", f"/campaigns/{campaign_id}", headers={"X-Api-Key": args.api_key})
        resp = conn.getresponse()
        body = json.loads(resp.read())
        poll_latencies.append((time.time() - t) * 1000)
        terminal = body["sentCount"] + body["failedCount"] + body["skippedCount"] + body["discardedCount"]
        samples.append((t, terminal))
        if t_ingested is None and body.get("ingested"):
            t_ingested = t
        if t_p99 is None and body["totalRecipients"] and terminal >= 0.99 * body["totalRecipients"]:
            t_p99 = t
        if body["status"] in ("COMPLETED", "FAILED"):
            t_done = t
            break
        print(f"  status={body['status']:<9} done={terminal}/{body['totalRecipients']}", end="\r")
        time.sleep(args.poll_interval)
    print(" " * 60)
    if t_done is None:
        sys.exit("timed out before the campaign finished")

    # Peak rate over 5-second windows of the polled progress.
    peak = 0.0
    for i, (ts, n) in enumerate(samples):
        for tj, nj in samples[i + 1:]:
            if tj - ts >= 5:
                peak = max(peak, (nj - n) / (tj - ts))
                break
    delivery_s = t_done - (t_ingested or t_uploaded)
    result = {
        "rows": args.rows,
        "upload_seconds": round(t_uploaded - t_start, 1),
        "ingest_seconds_after_upload": round((t_ingested or t_uploaded) - t_uploaded, 1),
        "ingest_rows_per_second": round(args.rows / max((t_ingested or t_uploaded) - t_start, 0.001)),
        "time_to_99_percent_terminal_seconds": round(t_p99 - (t_ingested or t_uploaded), 1) if t_p99 else None,
        "completion_seconds_after_ingest": round(delivery_s, 1),
        "delivery_jobs_per_second_average": round(args.rows / max(delivery_s, 0.001)),
        "delivery_jobs_per_second_peak_5s": round(peak),
        "final_status": body["status"],
        "sent": body["sentCount"], "failed": body["failedCount"],
        "poll_latency_ms_p50": round(statistics.median(poll_latencies), 1),
        "poll_latency_ms_p95": round(percentile(poll_latencies, 95), 1),
        "polls": len(poll_latencies),
    }
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()

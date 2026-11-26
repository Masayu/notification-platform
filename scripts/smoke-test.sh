#!/usr/bin/env bash
# Creates a 20-recipient campaign with the dev API key and waits until it is COMPLETED.
# Usage: scripts/smoke-test.sh [base-url] [api-key]
set -euo pipefail
BASE="${1:-http://localhost:8080}"
KEY="${2:-acme-dev-key}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "Checking health at $BASE ..."
curl -fsS "$BASE/actuator/health" | grep -q '"status":"UP"' || { echo "health is not UP"; exit 1; }

{
  echo "recipientId,email,phone"
  for i in $(seq 1 20); do printf 'r%d,user%d@example.com,+60123450%03d\n' "$i" "$i" "$i"; done
} > "$TMP/recipients.csv"

RESPONSE="$(curl -fsS -X POST "$BASE/campaigns" \
  -H "X-Api-Key: $KEY" -H "Idempotency-Key: smoke-$(date +%s)" \
  -F 'metadata={"tenantId":"acme","name":"smoke test","channel":"EMAIL","template":"Hello from the smoke test"};type=application/json' \
  -F "file=@$TMP/recipients.csv;type=text/csv")"
ID="$(echo "$RESPONSE" | sed -n 's/.*"id":"\([^"]*\)".*/\1/p')"
[ -n "$ID" ] || { echo "no campaign id in response: $RESPONSE"; exit 1; }
echo "Created campaign $ID"

for attempt in $(seq 1 90); do
  BODY="$(curl -fsS "$BASE/campaigns/$ID" -H "X-Api-Key: $KEY")"
  STATUS="$(echo "$BODY" | sed -n 's/.*"status":"\([A-Z_]*\)".*/\1/p' | head -1)"
  echo "  [$attempt] status=$STATUS"
  case "$STATUS" in
    COMPLETED) echo "$BODY"; curl -fsS "$BASE/actuator/prometheus" | grep -q '^notify_notifications_total' \
                 && echo "SMOKE TEST PASSED"; exit 0 ;;
    FAILED) echo "campaign failed: $BODY"; exit 1 ;;
  esac
  sleep 2
done
echo "timed out waiting for COMPLETED"; exit 1

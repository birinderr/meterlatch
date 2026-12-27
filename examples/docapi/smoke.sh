#!/usr/bin/env bash
# Sets up a product in a running MeterLatch, starts DocAPI, and uses it until the limit is reached.
# Needs curl, jq, openssl, Java 21, and MeterLatch running with the local profile.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
METERLATCH_URL="${METERLATCH_URL:-http://localhost:8080}"
DOCAPI_PORT="${DOCAPI_PORT:-8090}"
RUN="$(openssl rand -hex 6)"
LOG="$(mktemp)"

fail() { echo "FAILED: $*" >&2; echo "DocAPI log: $LOG" >&2; exit 1; }

control() { # method path body
  curl -sS --fail-with-body -X "$1" "$METERLATCH_URL/api/v2$2" \
    -H "Authorization: Bearer ${SESSION:-}" -H "Content-Type: application/json" -d "$3"
}

echo "1. Setting up a product with a quota of 3"
SESSION=$(curl -sS --fail-with-body -X POST "$METERLATCH_URL/api/v2/auth/register" -H "Content-Type: application/json" \
  -d "{\"email\":\"docapi-$RUN@example.com\",\"password\":\"$(openssl rand -hex 16)\"}" | jq -r .token)
WORKSPACE=$(control POST /workspaces '{"name":"DocAPI"}' | jq -r .id)
PROJECT="/workspaces/$WORKSPACE/projects/$(control POST "/workspaces/$WORKSPACE/projects" '{"slug":"docapi","name":"DocAPI"}' | jq -r .id)"
control POST "$PROJECT/meters" '{"key":"document_analyses","displayName":"Document analyses","unitLabel":"analyses"}' >/dev/null
PLAN="$PROJECT/plans/$(control POST "$PROJECT/plans" '{"key":"free","name":"Free"}' | jq -r .plan.id)"
control PUT "$PLAN/versions/1/limits" '{"limits":[{"meterKey":"document_analyses","monthlyQuota":3,"rateLimitRequests":100,"rateWindowSeconds":60}]}' >/dev/null
VERSION=$(control POST "$PLAN/versions/1/publish" '{}' | jq -r .plan.publishedVersionId)
CUSTOMER=$(control POST "$PROJECT/customers" '{"externalId":"ana"}' | jq -r .id)
control POST "$PROJECT/customers/$CUSTOMER/assignments" "{\"planVersionId\":\"$VERSION\",\"effective\":\"CURRENT\"}" >/dev/null
KEY=$(control POST "$PROJECT/keys" '{"label":"DocAPI","scopes":["ADMIT","READ"]}' | jq -r .secret)

echo "2. Starting DocAPI as a separate process on port $DOCAPI_PORT"
TOKEN="$(openssl rand -hex 16)"
METERLATCH_URL="$METERLATCH_URL" METERLATCH_PROJECT_KEY="$KEY" DOCAPI_CUSTOMERS="$TOKEN=ana" DOCAPI_PORT="$DOCAPI_PORT" \
  "${JAVA_HOME:+$JAVA_HOME/bin/}java" -jar "$ROOT/examples/docapi/target/docapi-0.1.0-SNAPSHOT.jar" >"$LOG" 2>&1 &
DOCAPI=$!
trap 'kill $DOCAPI 2>/dev/null || true' EXIT
for _ in $(seq 1 60); do
  kill -0 $DOCAPI 2>/dev/null || fail "DocAPI stopped"
  curl -s -o /dev/null "http://localhost:$DOCAPI_PORT/" && break
  sleep 0.5
done

analyze() { # request-key text expected-status
  local answer status
  answer=$(curl -sS -w '\n%{http_code}' -X POST "http://localhost:$DOCAPI_PORT/v1/text/analyze" \
    -H "Authorization: Bearer $TOKEN" -H "Idempotency-Key: $1" -H "Content-Type: application/json" \
    -d "$(jq -n --arg text "$2" '{text: $text}')")
  status="${answer##*$'\n'}"
  echo "   $1: $status ${answer%$'\n'*}"
  [ "$status" = "$3" ] || fail "expected $3"
}

used() {
  curl -sS --fail-with-body -H "Authorization: Bearer $KEY" \
    "$METERLATCH_URL/api/v2/usage/customers/ana/meters/document_analyses" | jq -r "$1"
}

echo "3. Three analyses fit, the fourth does not"
analyze request-1 "The first document" 200
analyze request-2 "The second document" 200
analyze request-3 "The third document" 200
analyze request-4 "One too many" 429

echo "4. Repeating the first request, and sending an empty one, use nothing"
analyze request-1 "The first document" 200
analyze request-5 "" 400
[ "$(used .usedUnits)" = 3 ] || fail "expected 3 used, got $(used .usedUnits)"

echo "5. The events arrive through Kafka"
for _ in $(seq 1 40); do
  [ "$(used .projectedUnits)" = 3 ] && break
  sleep 0.5
done
[ "$(used .projectedUnits)" = 3 ] || fail "expected 3 projected, got $(used .projectedUnits)"

grep -q "$KEY" "$LOG" && fail "the project key is in the log"
echo "PASSED: 3 used, 3 projected"

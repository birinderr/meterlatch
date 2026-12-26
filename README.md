# MeterLatch

Distributed usage metering and quota enforcement. This repository is being built in approved phases.

**Current status:** Phase 3 — Kafka projection, usage read APIs, and reconciliation.

PostgreSQL is authoritative for the hard monthly quota. Redis is authoritative for the short-window distributed rate limit. Kafka carries accepted usage to the metering ledger. The Angular demo comes in a later phase.

## Prerequisites

- Java 21
- Docker
- Maven 3.9+ (or the included wrapper)

## Local start

```bash
cp .env.example .env
docker compose --env-file .env -f infra/compose.yaml up -d
cd backend
export JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || echo /opt/homebrew/opt/openjdk@21)"
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Health: [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health)

### Admit one unit

The local profile seeds a synthetic DocumentAPI tenant. The API key is the local-only value in `.env.example`. The seeded plan allows 20 requests per 60-second window and 100 monthly units.

```bash
curl -sS -D - \
  -X POST http://localhost:8080/api/v1/usage/admit \
  -H "Authorization: Bearer ml_local_documentapi_demo_key_not_for_prod" \
  -H "Idempotency-Key: $(uuidgen | tr '[:upper:]' '[:lower:]')" \
  -H "Content-Type: application/json" \
  -d '{"feature":"api_calls","units":1}'
```

Replay the same `Idempotency-Key` to receive the original receipt with `Idempotency-Replayed: true`. Exact replays do not consume another rate-limit token.

### Read projected usage

```bash
curl -sS \
  -H "Authorization: Bearer ml_local_documentapi_demo_key_not_for_prod" \
  http://localhost:8080/api/v1/usage/summary

curl -sS \
  -H "Authorization: Bearer ml_local_documentapi_demo_key_not_for_prod" \
  http://localhost:8080/api/v1/reconciliation
```

Admission can succeed while Kafka is down. The accepted event stays in the PostgreSQL outbox and the projection catches up after the broker recovers.

## Tests

```bash
cd backend
export JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || echo /opt/homebrew/opt/openjdk@21)"
./mvnw verify
```

Integration tests use Testcontainers for PostgreSQL, Redis, and Kafka and require a running Docker daemon.

`verify` also writes a JaCoCo coverage report for unit and integration tests to `backend/target/site/jacoco/index.html`.

## Design notes for this phase

- Hard quota updates use one conditional SQL statement, so concurrent requests cannot push `used_units` above `quota_limit`.
- Rate limiting is a Redis Lua **fixed window**, not a token bucket. A fixed window is simpler and atomic, but a client can burst at a window boundary.
- Rate limits count requests, not units. They are separate from monthly `used_units`.
- If Redis is unavailable, new admissions fail closed with `503`. Committed idempotent replays still succeed from PostgreSQL.
- Rate-limit tokens are not exactly-once. Competing attempts may consume a token even if they later replay or fail quota. The hard quota remains the durable accounting boundary.
- The outbox relay claims rows with `FOR UPDATE SKIP LOCKED`, publishes to Kafka, then marks a row published only after broker acknowledgment. A crash after ack can publish the same `eventId` twice.
- The consumer inserts the ledger with `ON CONFLICT DO NOTHING` and increments the projection only for a new event. Kafka offsets are acknowledged after that database transaction commits.
- Delivery is at-least-once. Exactly-once is not claimed across Kafka and PostgreSQL. Duplicate deliveries are ignored by event ID.
- Reconciliation reads a repeatable-read snapshot. Ordinary lag is `PENDING`. Quota vs accepted decisions, or ledger vs projection, is `MISMATCH`. Replay re-enqueues the original event identity.

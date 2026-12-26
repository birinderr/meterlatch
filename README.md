# MeterLatch

Distributed usage metering and quota enforcement. This repository is being built in approved phases.

**Current status:** Phase 1 — foundation and synchronous admission against PostgreSQL.

PostgreSQL is authoritative for the hard monthly quota. Redis rate limiting, Kafka projection, reconciliation, and the Angular demo come in later phases.

## Prerequisites

- Java 21
- Docker
- Maven 3.9+ (or the included wrapper after it is generated)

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

The local profile seeds a synthetic DocumentAPI tenant. The API key is the local-only value in `.env.example`.

```bash
curl -sS -D - \
  -X POST http://localhost:8080/api/v1/usage/admit \
  -H "Authorization: Bearer ml_local_documentapi_demo_key_not_for_prod" \
  -H "Idempotency-Key: $(uuidgen | tr '[:upper:]' '[:lower:]')" \
  -H "Content-Type: application/json" \
  -d '{"feature":"api_calls","units":1}'
```

Replay the same `Idempotency-Key` to receive the original receipt with `Idempotency-Replayed: true`.

## Tests

```bash
cd backend
export JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || echo /opt/homebrew/opt/openjdk@21)"
./mvnw verify
```

Phase 1 integration tests use Testcontainers and require a running Docker daemon.

## Design notes for this phase

- Hard quota updates use one conditional SQL statement, so concurrent requests cannot push `used_units` above `quota_limit`.
- Idempotency is bound to `(tenant_id, idempotency_key)` plus a request fingerprint of feature and units.
- An accepted decision and its canonical outbox row are written in the same database transaction. Kafka publishing is not part of Phase 1.

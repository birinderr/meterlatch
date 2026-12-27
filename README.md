# MeterLatch

Distributed usage metering and quota enforcement. This repository is being built in approved phases.

**Current status:** Version 2, Phase 1. Developers can create an account and set up a product: meters, versioned plans, and customers. These plans are saved but **not enforced yet**; project API keys and enforcement come in Phase 2. The guest demo and the v1 API work as before.

PostgreSQL is authoritative for the hard monthly quota. Redis is authoritative for the short-window distributed rate limit. Kafka carries accepted usage to the metering ledger. The Angular app lets a visitor try all of this in a temporary tenant without signing up.

## Prerequisites

- Java 21
- Docker
- Maven 3.9+ (or the included wrapper)
- Node 24.15+ for the frontend (`.nvmrc` pins the version used here)

## Local start

```bash
cp .env.example .env
docker compose --env-file .env -f infra/compose.yaml up -d
cd backend
export JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || echo /opt/homebrew/opt/openjdk@21)"
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Health: [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health)

### Open the demo

In a second terminal, from the repository root:

```bash
nvm install   # reads .nvmrc
cd frontend
npm ci
npm start
```

Open [http://localhost:4200](http://localhost:4200). The API allows browser requests from this origin only; set `METERLATCH_ALLOWED_ORIGINS` to change it.

| Screen | What it shows |
| --- | --- |
| Home | What MeterLatch does, in plain words, and the five stories |
| Stories | One everyday story per scenario, listed below |
| Receipts | Each accepted request from charged, to sent, to counted |
| Check the books | Charged and recorded totals, missing events, and release or replay |
| Your product | Sign in, then set up meters, plans, and customers |

| Story | What it demonstrates |
| --- | --- |
| Concert tickets | Hard quota under concurrent load |
| Paying twice | Idempotent retries and key conflicts |
| The busy café | Short-window rate limiting |
| The lost parcel | A delayed event, reconciliation, and repair |
| Your phone plan | Normal metering |

The animation replays the results returned by the API, one at a time and in request order. It is slowed down on purpose, and the page shows how long the run really took. Visitors who prefer reduced motion see the result at once. Turn on **Technical details** in the header for HTTP statuses, event IDs, and the raw totals.

If the API cannot be reached, the app says so and offers an **offline simulation**. It runs only in the browser, is labelled on every screen, never starts by itself, and does not demonstrate PostgreSQL, Redis, or Kafka.

### Set up a product

Open **Your product**, create an account, and follow the setup steps. The same steps over HTTP (needs `jq`):

```bash
API=http://localhost:8080/api/v2
post() { curl -sS -X "${3:-POST}" "$API$1" -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d "$2"; }

TOKEN=$(post /auth/register "{\"email\":\"dev-$(date +%s)@example.com\",\"password\":\"a local test password\"}" | jq -r .token)
W=$(post /workspaces '{"name":"Acme"}' | jq -r .id)
P=/workspaces/$W/projects/$(post /workspaces/$W/projects '{"slug":"docs-api","name":"Docs API"}' | jq -r .id)
post $P/meters '{"key":"pages_processed","displayName":"Pages processed","unitLabel":"pages"}' | jq
PLAN=$P/plans/$(post $P/plans '{"key":"free","name":"Free"}' | jq -r .plan.id)
post $PLAN/versions/1/limits '{"limits":[{"meterKey":"pages_processed","monthlyQuota":500,"rateLimitRequests":10,"rateWindowSeconds":60}]}' PUT | jq
VERSION=$(post $PLAN/versions/1/publish '{}' | jq -r .plan.publishedVersionId)
CUSTOMER=$P/customers/$(post $P/customers '{"externalId":"customer-42"}' | jq -r .id)
post $CUSTOMER/assignments "{\"planVersionId\":\"$VERSION\",\"effective\":\"CURRENT\"}" | jq
```

New accounts are open in the `local` profile only. Elsewhere, set `METERLATCH_REGISTRATION_ENABLED=true` to open them.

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

cd ../frontend
npm ci
npm test -- --watch=false
npm run build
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

### Accounts and product setup

- The new tables are in a separate `control` schema, added by migration `V4`. No v1 table was changed.
- Passwords are stored as BCrypt hashes. Sessions are random tokens that last 12 hours; only the token's hash is stored, and the browser keeps the token in memory, so reloading the page signs out.
- Sign-in is limited to 10 attempts per account in 15 minutes, plus a shared limit. Someone who knows an email address can therefore block its new sign-ins for a while; sessions already open keep working. There is no per-IP limit.
- People's sessions work only on `/api/v2`, and v1 API keys only on `/api/v1`.
- Another user's workspace answers `404`, the same as one that does not exist. A viewer can read but gets `403` on changes.
- A published plan version never changes. Editing a plan means publishing a new version, and customers stay on the version they were given.
- A customer's plan never changes in the middle of a UTC month. The first plan starts at once; later changes start next month.
- Each setup change locks its project, so racing edits and publishes are applied one at a time. Metering does not take this lock.
- Every change is written to `control.audit_log` in the same transaction. There is no screen for it yet.
- There is no email verification or password reset yet, and no way to invite other people to a workspace.

### Guest demo

- Demo endpoints exist only when `meterlatch.demo.enabled` is true, which the `local` and `demo` profiles set.
- Each session is a separate tenant with a random token. Only the token's hash is stored, and the browser keeps the token in memory.
- A demo token can read its own data and start bounded runs. It cannot call the admission endpoint directly.
- Limits: 30 minutes and 5 runs per session, one run at a time, at most 100 requests per run, 50 active sessions, 60 new sessions per hour, and 300 runs per day. The hourly and daily limits use Redis and fail closed.
- Runs call the same admission service as real tenants. Results are measured, not scripted.
- Expired sessions are rejected at once and deleted five minutes later. Late events for an expired session are ignored, so cleanup cannot be undone.
- The hourly and daily limits are shared by all visitors. There is no per-IP limit, so one visitor could use up the shared allowance.

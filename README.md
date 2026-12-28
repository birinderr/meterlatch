# MeterLatch

Manage customer usage allowances and enforce quotas inside your application using MeterLatch's API.

A developer creates a product, defines what to count, publishes plans, registers customers, and asks MeterLatch before each piece of work. MeterLatch admits the work or refuses it when the monthly quota or the short-window rate limit is used up. A visitor can try the same product in a temporary guest workspace.

**Current status:** Version 2 is hosted. The website is [https://meterlatch.vercel.app](https://meterlatch.vercel.app). Hosting details and free-tier limits are in [docs/hosting.md](docs/hosting.md).

PostgreSQL is authoritative for the hard monthly quota. Redis is authoritative for the short-window distributed rate limit. Kafka carries accepted usage to the metering ledger. Units are counted when a request is accepted, before the caller's own work runs.

The API contract is in [docs/openapi.yaml](docs/openapi.yaml). Local admission measurements are in [docs/benchmarks.md](docs/benchmarks.md). A local walkthrough with screenshots is in [docs/walkthrough.md](docs/walkthrough.md).

![Visitor home](docs/screenshots/home.jpg)

## Prerequisites

- Java 21
- Docker
- Maven 3.9+ (or the included wrapper)
- Node 24.15+ for the frontend (`.nvmrc` pins the version used here)

## Local start

From a fresh checkout, with Docker running:

```bash
cp .env.example .env
docker compose --env-file .env -f infra/compose.yaml up -d --wait
cd backend
export JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || echo /opt/homebrew/opt/openjdk@21)"
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

`--wait` returns after PostgreSQL, Redis, and Kafka report healthy. On Linux, set `JAVA_HOME` to the Java 21 install if `/usr/libexec/java_home` is missing. No paid signup is needed locally. Flyway applies the migrations on startup. The `local` profile seeds a synthetic v1 tenant and opens account registration.

Health: [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health)

### Open the demo

In a second terminal, from the repository root:

```bash
nvm install   # reads .nvmrc
cd frontend
npm ci
npm start
```

Open [http://localhost:4200](http://localhost:4200). The website sends `/api` and `/actuator` to the local API, so the browser stays on one site and can keep the session cookie. Direct API calls from another origin are still limited to `METERLATCH_ALLOWED_ORIGINS`.

| Screen | What it shows |
| --- | --- |
| Home | One sentence, then Get started, Try live demo, or Sign in |
| Stories | One everyday story per scenario, listed below |
| Receipts | Each accepted request from charged, to sent, to counted |
| Check the books | Charged and recorded totals, missing events, and release or replay |
| Your product | A guest visit or a signed-in product: overview, playground, usage, alerts, customers, plans, keys, and records |

| Story | What it demonstrates |
| --- | --- |
| Concert tickets | Hard quota under concurrent load |
| Paying twice | Idempotent retries and key conflicts |
| The busy café | Short-window rate limiting |
| The lost parcel | A delayed event, reconciliation, and repair |
| Your phone plan | Normal metering |

The animation replays the results returned by the API, one at a time and in request order. It is slowed down on purpose, and the page shows how long the run really took. Visitors who prefer reduced motion see the result at once. Turn on **Technical details** in the header for HTTP statuses, event IDs, and the raw totals.

If the API cannot be reached, the app says so and offers an **offline simulation**. It runs only in the browser, is labelled on every screen, never starts by itself, and does not demonstrate PostgreSQL, Redis, or Kafka.

### Try it without an account

On the home page, choose **Try live demo**. That creates a guest workspace that expires, already filled with Docs API, one meter, a Free plan of 3 analyses, and one sample customer. Open **Playground** and send a request, send the same request twice, or send five at once. The answers are real admissions. Usage and Records show the same numbers afterwards.

A guest visit is capped: one product, a few customers, and a small number of playground requests. It cannot open anyone else's workspace. When the visit ends, access stops immediately, and the workspace is deleted after a short grace period.

If the live system cannot be reached, the home page says **OFFLINE SIMULATION** and does not start a visit. The stories can still be tried as a browser simulation, clearly labelled, and they are not mixed with a live workspace.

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

Then create a project key and send a request with it:

```bash
KEY=$(post $P/keys '{"label":"My server","scopes":["ADMIT","READ"]}' | jq -r .secret)   # shown once
curl -sS -i "$API/usage/admit" -H "Authorization: Bearer $KEY" -H "Idempotency-Key: operation-0001" \
  -H "Content-Type: application/json" -d '{"customerId":"customer-42","meterKey":"pages_processed","units":3}'
curl -sS "$API/usage/customers/customer-42/meters/pages_processed" -H "Authorization: Bearer $KEY" | jq
```

New accounts are open in the `local` profile only. Elsewhere, set `METERLATCH_REGISTRATION_ENABLED=true` to open them.

### See usage and check the records

The **Usage**, **Alerts** and **Records** pages show this in the app. Over HTTP, with `$P` and `$TOKEN` from above:

| Request | Answer |
| --- | --- |
| `GET $P/usage/summary?meterId=&period=2026-12` | Month totals, and customers closest to their limit first |
| `GET $P/usage/daily?meterId=&from=&to=` | Units per UTC day, at most 92 days |
| `GET $P/usage/decisions?meterId=&customerId=&status=&period=` | Each request and how far its event has got |
| `GET $P/customers/{id}/usage` | One customer's allowance on every meter |
| `GET $P/alerts?unread=true`, `POST $P/alerts/{id}/read` | Alerts at 80% and 100% |
| `GET $P/reconciliation?meterId=&period=` | Whether the records match, and what is missing |
| `POST $P/reconciliation/{eventId}/replay` | Sends a missing event again |
| `GET $P/audit` | Who changed what |

### Connect a Java app

`integrations/java-client` is a small client that needs only Java 21 and Jackson. It is not published anywhere, so install it locally first:

```bash
backend/mvnw -f integrations/java-client/pom.xml install
```

```java
MeterLatchClient meterLatch = MeterLatchClient.builder("https://meterlatch.example.com", projectKey).build();

switch (meterLatch.admit("customer-42", "pages_processed", 3, operationId)) {
    case AdmitResult.Accepted ok -> doTheWork();
    case AdmitResult.QuotaExceeded no -> tellTheCustomer(no.resetsAt());
    case AdmitResult.RateLimited wait -> tryAgainAfter(wait.retryAfter());
}
```

It retries network failures and `502`, `503`, `504` with the same operation ID, so a lost answer is not counted twice. If no answer arrives it throws, and the work should not be done.

`examples/docapi` is a separate application that sells text analysis and uses the client. With the backend running in the `local` profile, this sets up a product with a quota of 3, starts DocAPI on port 8090, and uses it until it is refused:

```bash
backend/mvnw -f examples/docapi/pom.xml verify
examples/docapi/smoke.sh
```

### Admit one unit with the v1 API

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

cd ..
backend/mvnw -f integrations/java-client/pom.xml install
backend/mvnw -f examples/docapi/pom.xml verify

cd frontend
npm ci
npm test -- --watch=false
npm run build
```

Integration tests use Testcontainers for PostgreSQL, Redis, and Kafka and require a running Docker daemon.

`verify` also writes a JaCoCo coverage report for unit and integration tests to `backend/target/site/jacoco/index.html`.

GitHub Actions runs the same backend, Java client, DocAPI, and website checks on every push.

A local admission load test is in `scripts/load_test.py`. The measured laptop results are in [docs/benchmarks.md](docs/benchmarks.md).

## Hosted demo

The public site is [https://meterlatch.vercel.app](https://meterlatch.vercel.app). The API is [https://meterlatch-api.onrender.com](https://meterlatch-api.onrender.com). The website rewrites `/api` and `/actuator` to that API, so the browser stays on one origin. Registration is closed. A visitor can use **Try live demo**.

The free hosts can sleep or pause. See [docs/hosting.md](docs/hosting.md). If the API is down, the website labels the stories as an offline simulation.

## Architecture

```mermaid
flowchart LR
    Console[Angular console] --> Control[Control API]
    App[Customer backend] --> Admit[Admission API]
    Control --> DB[(PostgreSQL)]
    Admit --> Redis[(Redis rate limit)]
    Admit --> DB
    Relay[Outbox relay] --> DB
    Relay --> Kafka[Kafka]
    Kafka --> Consumer[Metering consumer]
    Consumer --> DB
```

- The hard monthly quota is a conditional PostgreSQL update. Redis only holds the short-window request limit.
- A published plan version never changes. A customer's plan does not change in the middle of a UTC month.
- Accepted work writes the quota, the receipt, and the outbox row in one transaction. Kafka is not on that path.
- Delivery is at-least-once. The consumer counts each event ID once.
- Reconciliation compares the records and can replay the original event. It does not edit the quota.
- People sign in with a session cookie. A customer's server uses a project key. Those credentials do not work on each other's routes.
- A free public host can sleep. That is a hosting limit, not a change to the quota rules.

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
- Passwords are stored as BCrypt hashes. Sessions are random tokens that last 12 hours; only the token's hash is stored. The browser keeps the token in an HttpOnly cookie, so a reload stays signed in. Script on the page cannot read the cookie. A change from the browser also needs the CSRF cookie.
- Sign-in is limited to 10 attempts per account in 15 minutes, plus a shared limit. Someone who knows an email address can therefore block its new sign-ins for a while; sessions already open keep working. There is no per-IP limit.
- People's sessions work only on `/api/v2`, and v1 API keys only on `/api/v1`.
- Another user's workspace answers `404`, the same as one that does not exist. A viewer can read but gets `403` on changes.
- A published plan version never changes. Editing a plan means publishing a new version, and customers stay on the version they were given.
- A customer's plan never changes in the middle of a UTC month. The first plan starts at once; later changes start next month.
- Each setup change locks its project, so racing edits and publishes are applied one at a time. Metering does not take this lock.
- Every change is written to `control.audit_log` in the same transaction. The Records page shows it.
- There is no email verification or password reset yet, and no way to invite other people to a workspace.

### Project keys and enforcement

- A project key works only on `/api/v2/usage`, and a person's session only on the rest of `/api/v2`. Keys are shown once and stored as hashes. Revoking one takes effect on the next request.
- The usage endpoints send no CORS headers, because a project key must not be used from a browser.
- Migration `V5` adds new tables next to the v1 ones and does not move v1 data. Both kinds of usage share one outbox, one relay, and one topic; events for projects have `schemaVersion` 2.
- Deploy a consumer that understands version 2 before any server starts to produce it. An older consumer sends those events to the dead-letter topic.
- A request takes a shared lock on its customer row, and a plan change or disabling takes an exclusive one. Requests do not block each other on this lock, and none is decided on a half-applied change.
- The month's first request fixes the plan version and limit for that month.
- A repeated operation ID returns the first answer, even after the plan or key has changed. A quota refusal is remembered too: once more quota is available, use a new operation ID.
- The consumer counts a version 2 event only if it matches an accepted request in the database. Anything else goes to the dead-letter topic.
- `GET /api/v2/usage/customers/...` is for display. Only `admit` may be used to allow work.
- Units are counted when a request is accepted, before the work is done. There is no refund if the work then fails; retry it with the same operation ID.

### Usage reports, alerts and recovery

- Reports are per meter, because units of different meters cannot be added. `usedUnits` is exact and comes from the quota tables. `projectedUnits`, the daily chart and the alerts arrive through Kafka and can lag.
- The consumer writes the ledger row, monthly total, daily total and any alert in one transaction, and only for an event it has not seen before.
- There is one alert per customer, meter, month and threshold (80% and 100%). Alerts appear in the app only; there is no email.
- Reconciliation compares the quota, accepted requests, ledger, monthly total and daily totals for each customer before adding them up, so opposite errors cannot hide each other. An event missing for longer than the grace period (30 seconds by default) is `OVERDUE`.
- "Send it again" puts the original event, with its original ID, back in the outbox. It never changes the quota, needs an owner, and is written to the history.
- Requests refused by the rate limit are not stored, so they are not in the reports.
- Days and months are UTC.
- Migration `V6` fills the daily totals and alerts from existing usage. Stop consumers older than this version first: one that runs during or after the migration writes no daily totals or alerts.

### Guest demo

- Demo endpoints exist only when `meterlatch.demo.enabled` is true, which the `local` and `demo` profiles set.
- Each session is a separate tenant with a random token. Only the token's hash is stored, and the browser keeps the token in memory.
- A demo token can read its own data and start bounded runs. It cannot call the admission endpoint directly.
- Limits: 30 minutes and 5 runs per session, one run at a time, at most 100 requests per run, 50 active sessions, 60 new sessions per hour, and 300 runs per day. The hourly and daily limits use Redis and fail closed.
- Runs call the same admission service as real tenants. Results are measured, not scripted.
- Expired sessions are rejected at once and deleted five minutes later. Late events for an expired session are ignored, so cleanup cannot be undone.
- The hourly and daily limits are shared by all visitors. There is no per-IP limit, so one visitor could use up the shared allowance.

### Guest visits and the playground

- A guest visit is a real workspace of type `GUEST`, added by migration `V7`. It is not the v1 demo tenant. The same meters, plans, quota, rate limit, and records apply.
- The visit uses an ordinary session cookie. The guest user cannot create a second workspace, and the caps are enforced on the server. A reload keeps the visit until it expires or the person signs out.
- Playground requests do not put a project key in the browser. The server admits them with a key whose secret is never returned, through the same admission service as a customer's app. A signed-in owner can use the same playground on their own product.
- Holding a record back only delays that guest's own outbox row. Letting it through publishes the original event. A late event cannot recreate a guest workspace after cleanup has deleted it.
- Migration `V8` records which product a playground attempt belongs to.
- New visits share hourly and daily Redis limits, and those limits fail closed. There is still no per-IP limit.

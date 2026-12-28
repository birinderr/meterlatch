# Hosting

There is no public MeterLatch URL. A free hosted demo has not been created, because the required accounts have not been provided and no paid resource will be opened.

This page records the intended free layout, the current provider limits checked on 28 December 2026, and the exact blocker.

## Intended free layout

| Piece | Intended free host | Why |
| --- | --- | --- |
| Website | Vercel Hobby | Static Angular build. Hobby is for personal, non-commercial use. |
| API and worker | Render free web service | One JVM with the `demo` profile. Combined process, 512 MB class memory. |
| PostgreSQL | Supabase free | Persistent product data. Free projects pause after a week of inactivity. |
| Redis | Upstash free | TLS Redis with Lua. Free tier is 500,000 commands a month. |
| Kafka | Aiven free | Managed Kafka. Free tier allows 5 topics with 2 partitions each. |

The browser must keep talking to one site, because the session lives in an HttpOnly cookie. After a Render URL exists, Vercel should rewrite `/api/*` and `/actuator/*` to that API. The rewrite destinations are not filled in, because inventing a host name would be a fake demo link.

`frontend/vercel.json` currently only sends unknown website paths to `index.html`. Add the API rewrites in front of that rule after the API is actually deployed.

If the website is later put on Vercel, set the project root to `frontend`, build with `npm ci && npm run build`, and publish `dist/frontend/browser`.

The `Dockerfile` builds the backend jar and starts the `demo` profile. Registration stays closed unless `METERLATCH_REGISTRATION_ENABLED=true`. Guest visits stay available.

## Cookie and HTTPS notes

- Session cookie: `ml_session`, HttpOnly, SameSite=Lax, Secure when the request is HTTPS.
- The `demo` profile trusts forwarded headers, so a TLS-terminating host can mark the request secure.
- CSRF cookie: `XSRF-TOKEN`. Browser changes send `X-XSRF-TOKEN`.
- Project keys stay on `/api/v2/usage` and send no CORS headers.

## Environment the API would need

Set these on the host. Do not commit them.

| Variable | Purpose |
| --- | --- |
| `SPRING_DATASOURCE_URL` | JDBC URL. Use SSL. Prefer a session connection for Flyway, not a transaction pooler. |
| `SPRING_DATASOURCE_USERNAME` | Database user |
| `SPRING_DATASOURCE_PASSWORD` | Database password |
| `SPRING_DATA_REDIS_URL` | `rediss://` URL for Upstash |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | Kafka bootstrap servers |
| `SPRING_KAFKA_SECURITY_PROTOCOL` | `SASL_SSL` on Aiven |
| Kafka SASL and trust settings | From the Kafka host. Keep certificates out of git. |
| `METERLATCH_ALLOWED_ORIGINS` | The website origin, if any browser calls the API from another origin |
| `PORT` | Host port. The app already reads `PORT`. |

Create Kafka topics `usage.accepted.v1` and `usage.accepted.dlt.v1` with 2 partitions on the Aiven free tier. Local Compose uses 3 partitions.

## Provider limits that affect a demo

Checked against the providers' own pages on 28 December 2026:

- [Render free](https://render.com/docs/free): web services spin down after 15 idle minutes and take about a minute to wake. Free Render Postgres expires after 30 days, which is why this plan uses Supabase instead. Free instances are not for production.
- [Vercel Hobby](https://vercel.com/docs/plans/hobby): free personal plan with included bandwidth and request limits.
- [Supabase pricing](https://supabase.com/pricing): free projects pause after 1 week of inactivity. 500 MB database.
- [Upstash Redis billing](https://upstash.com/docs/redis/overall/billing): free database, Lua supported, TLS required.
- [Aiven Kafka free tier](https://aiven.io/docs/products/kafka/free-tier/kafka-free-tier): no credit card. Idle services power off. **The free Kafka tier is being retired on 16 January 2027.** After that date a lasting free Kafka host is not available from Aiven.

A free host can sleep. Admission that already committed stays in PostgreSQL. Usage reports catch up after Kafka is running again. None of these services promise 24/7 uptime.

## Current blocker

No Render, Vercel, Supabase, Upstash, or Aiven account has been provided for this repository. Nothing has been deployed. No hosted URL is claimed.

To continue hosting later, those free accounts are needed, plus a decision about Kafka after 16 January 2027. Paid plans will not be opened from this work.

Until then, run the product locally. If the website cannot reach the API, it labels the stories as an offline simulation and does not mix that simulation with a live workspace.

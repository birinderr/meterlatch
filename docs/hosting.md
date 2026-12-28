# Hosting

The free demo is live.

| Surface | URL |
| --- | --- |
| Website | [https://meterlatch.vercel.app](https://meterlatch.vercel.app) |
| API | [https://meterlatch-api.onrender.com](https://meterlatch-api.onrender.com) |

Share the website. The browser talks only to that origin. Vercel rewrites `/api/*` and `/actuator/*` to the Render API, so the session cookie stays first-party.

Checked on 28 December 2026:

- `GET /actuator/health` through the website returned `UP`.
- `GET /api/v2/auth/config` returned `registrationEnabled: false`.
- **Try live demo** created a guest workspace. One playground request was accepted. Usage showed 1 of 3 analyses, and Records showed the counted and recorded totals matching. Reloading the usage page kept the guest visit signed in.

## Free layout

| Piece | Host | What it is |
| --- | --- | --- |
| Website | Vercel Hobby | Static Angular build. Root directory `frontend`, build `npm run build`, output `dist/frontend/browser`. |
| API and worker | Render free web service, Frankfurt | One JVM from the repository `Dockerfile`, `demo` profile, branch `main`. |
| PostgreSQL | Supabase free | Session pooler on port `5432`, with `sslmode=require`. The direct host is IPv6-only on the free plan, and Render cannot reach it. |
| Redis | Upstash free | TLS Redis. The Spring URL must start with `rediss://`. |
| Kafka | ntail free, EU | Cluster `meterlatch`. Topics `usage.accepted.v1` and `usage.accepted.dlt.v1`, 3 partitions each. |

`frontend/vercel.json` sends API and health paths to Render, then sends other paths to `index.html`.

The `demo` profile keeps registration closed unless `METERLATCH_REGISTRATION_ENABLED=true`. Guest visits stay available. No local API key is seeded.

## Cookie and HTTPS notes

- Session cookie: `ml_session`, HttpOnly, SameSite=Lax, Secure when the request is HTTPS.
- The `demo` profile trusts forwarded headers, so a TLS-terminating host can mark the request secure.
- CSRF cookie: `XSRF-TOKEN`. Browser changes send `X-XSRF-TOKEN`.
- Project keys stay on `/api/v2/usage` and send no CORS headers.
- The Connect page curl example uses the website origin, not the Render host.

## Environment on Render

These are set on the Render service. They are not in git.

| Variable | Purpose |
| --- | --- |
| `SPRING_DATASOURCE_URL` | JDBC URL for the Supabase session pooler, with `sslmode=require` |
| `SPRING_DATASOURCE_USERNAME` | Session-pooler user, `postgres.` plus the project ref |
| `SPRING_DATASOURCE_PASSWORD` | Database password |
| `SPRING_DATA_REDIS_URL` | Upstash URL starting with `rediss://` |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | `meterlatch.eu.cluster.ntail.io:9092` |
| `SPRING_KAFKA_SECURITY_PROTOCOL` | `SASL_SSL` |
| `SPRING_KAFKA_PROPERTIES_SASL_MECHANISM` | `PLAIN` |
| `SPRING_KAFKA_PROPERTIES_SASL_JAAS_CONFIG` | SASL username and password for the ntail principal |

Render supplies `PORT`. The Vercel project has no environment variables.

## Limits that affect the demo

Checked against the providers' own pages on 28 December 2026:

- [Render free](https://render.com/docs/free): the web service spins down after 15 idle minutes and takes about a minute to wake. Free instances are not for production.
- [Vercel Hobby](https://vercel.com/docs/plans/hobby): free personal plan. Hobby is for personal, non-commercial use.
- [Supabase pricing](https://supabase.com/pricing): a free project pauses after 1 week of inactivity. The database limit is 500 MB.
- [Upstash Redis billing](https://upstash.com/docs/redis/overall/billing): one free database, 250 MB, 500,000 commands a month. TLS cannot be turned off. Adding a payment method moves the account off the free plan.
- [ntail free plan](https://ntail.io/free/): one cluster, 200 KiB/s in, 400 KiB/s out, 1-day retention, 10 topics, 64 partitions. TLS and SASL are required. The free plan has no stated end date.

A quiet Render service can sleep. Admission that already committed stays in PostgreSQL. Usage reports catch up after Kafka is running again. ntail keeps Kafka events for one day; PostgreSQL remains the source of truth. None of these services promise 24/7 uptime.

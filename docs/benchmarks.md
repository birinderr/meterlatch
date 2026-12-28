# Local admission load test

These numbers were measured on one laptop. They are not a hosted-capacity claim and they are not a production SLA.

## How to repeat it

Start the local stack, then run the packaged backend. A second copy can listen on another port.

```bash
python3 scripts/load_test.py --base-url http://localhost:8080
python3 scripts/load_test.py --base-url http://localhost:8080 --base-url http://localhost:8081
```

The script creates its own product with a high monthly quota and a high short-window rate limit, warms the admit path, then sends concurrent `POST /api/v2/usage/admit` requests. Correctness under a tight quota is covered by the integration tests, not by this run.

## Machine and settings

| Item | Value |
| --- | --- |
| Measured at | 2026-12-28, one-replica run then two-replica run |
| Machine | Apple M4, 10 cores, 16 GB RAM, macOS Darwin 25.2.0 arm64 |
| Java | OpenJDK 21.0.13.1 |
| Python | 3.15.2 |
| Backend | `backend/target/meterlatch-backend-0.1.0-SNAPSHOT.jar`, `local` profile |
| PostgreSQL | 17.12 in Docker Compose |
| Redis | 7.4.12 in Docker Compose |
| Kafka | 4.4.0 in Docker Compose |
| Concurrency | 20 |
| Warm-up | 40 requests |
| Measured requests | 400 distinct admissions, 1 unit each |
| Quota / rate limit | 100,000 / 100,000 per 60 seconds |

## Results

Every measured request returned HTTP 200.

| Replicas | Duration | Throughput | p50 | p95 | p99 | max |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 1.186 s | 337.30 req/s | 50.50 ms | 120.13 ms | 142.10 ms | 160.16 ms |
| 2 | 1.559 s | 256.62 req/s | 63.07 ms | 169.31 ms | 227.19 ms | 259.73 ms |

One-replica status counts: `{200: 400}`. Two-replica status counts: `{200: 400}`.

## Limitations

- The run is short. A longer run on the same laptop could move these numbers.
- Both API copies, PostgreSQL, Redis, and Kafka shared one machine.
- In this measurement the two-replica run was slower than the one-replica run. That is the recorded result, not a claim that a second process always helps or always hurts.
- These figures do not describe Render, Vercel, or any other hosted service.

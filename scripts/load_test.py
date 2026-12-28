#!/usr/bin/env python3
"""Measure local v2 admission latency and throughput.

The script creates its own product, warms the path, then sends concurrent
admissions. It prints the machine, settings, and measured results. It does
not invent numbers.
"""

from __future__ import annotations

import argparse
import json
import os
import platform
import statistics
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--base-url",
        action="append",
        dest="base_urls",
        help="API base URL. Repeat to spread measured requests across replicas.",
    )
    parser.add_argument("--concurrency", type=int, default=20)
    parser.add_argument("--requests", type=int, default=400)
    parser.add_argument("--warmup", type=int, default=40)
    parser.add_argument("--quota", type=int, default=100_000)
    parser.add_argument("--rate-limit", type=int, default=100_000)
    return parser.parse_args()


class Api:
    def __init__(self, base_url: str) -> None:
        self.base_url = base_url.rstrip("/")

    def call(self, method: str, path: str, body: dict | None = None, token: str | None = None,
             idempotency_key: str | None = None) -> tuple[int, dict | str, float]:
        data = None if body is None else json.dumps(body).encode()
        request = urllib.request.Request(self.base_url + path, data=data, method=method)
        request.add_header("Content-Type", "application/json")
        # A Bearer header skips the browser CSRF check. Setup calls that have no
        # session yet send a placeholder so the local script can register.
        request.add_header("Authorization", f"Bearer {token or 'load-test-setup'}")
        if idempotency_key is not None:
            request.add_header("Idempotency-Key", idempotency_key)
        started = time.perf_counter()
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                raw = response.read().decode()
                elapsed_ms = (time.perf_counter() - started) * 1000
                return response.status, json.loads(raw) if raw else {}, elapsed_ms
        except urllib.error.HTTPError as error:
            raw = error.read().decode()
            elapsed_ms = (time.perf_counter() - started) * 1000
            try:
                parsed: dict | str = json.loads(raw) if raw else {}
            except json.JSONDecodeError:
                parsed = raw
            return error.code, parsed, elapsed_ms


def setup_product(api: Api, quota: int, rate_limit: int) -> str:
    stamp = uuid.uuid4().hex[:10]
    status, registered, _ = api.call("POST", "/api/v2/auth/register", {
        "email": f"load-{stamp}@example.com",
        "password": "a local test password",
    })
    if status != 201:
        raise SystemExit(f"register failed: {status} {registered}")
    token = registered["token"]

    def control(method: str, path: str, body: dict | None = None) -> dict:
        code, payload, _ = api.call(method, path, body, token)
        if code not in (200, 201):
            raise SystemExit(f"{method} {path} failed: {code} {payload}")
        return payload

    workspace = control("POST", "/api/v2/workspaces", {"name": "Load test"})
    project = control("POST", f"/api/v2/workspaces/{workspace['id']}/projects", {
        "slug": "load-test",
        "name": "Load test",
    })
    project_path = f"/api/v2/workspaces/{workspace['id']}/projects/{project['id']}"
    control("POST", f"{project_path}/meters", {
        "key": "api_calls",
        "displayName": "API calls",
        "unitLabel": "calls",
    })
    plan = control("POST", f"{project_path}/plans", {"key": "load", "name": "Load"})
    plan_path = f"{project_path}/plans/{plan['plan']['id']}"
    control("PUT", f"{plan_path}/versions/1/limits", {
        "limits": [{
            "meterKey": "api_calls",
            "monthlyQuota": quota,
            "rateLimitRequests": rate_limit,
            "rateWindowSeconds": 60,
        }],
    })
    published = control("POST", f"{plan_path}/versions/1/publish", {})["plan"]
    customer = control("POST", f"{project_path}/customers", {"externalId": "load-customer"})
    control("POST", f"{project_path}/customers/{customer['id']}/assignments", {
        "planVersionId": published["publishedVersionId"],
        "effective": "CURRENT",
    })
    key = control("POST", f"{project_path}/keys", {
        "label": "Load test",
        "scopes": ["ADMIT", "READ"],
    })
    return key["secret"]


def admit(api: Api, project_key: str) -> tuple[int, float]:
    status, _, elapsed_ms = api.call(
        "POST",
        "/api/v2/usage/admit",
        {"customerId": "load-customer", "meterKey": "api_calls", "units": 1},
        project_key,
        str(uuid.uuid4()),
    )
    return status, elapsed_ms


def percentile(values: list[float], fraction: float) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    index = min(len(ordered) - 1, max(0, round((len(ordered) - 1) * fraction)))
    return ordered[index]


def run_batch(apis: list[Api], project_key: str, count: int, concurrency: int) -> tuple[list[float], dict[int, int], float]:
    latencies: list[float] = []
    statuses: dict[int, int] = {}
    started = time.perf_counter()
    with ThreadPoolExecutor(max_workers=concurrency) as pool:
        futures = [pool.submit(admit, apis[index % len(apis)], project_key) for index in range(count)]
        for future in as_completed(futures):
            status, elapsed_ms = future.result()
            latencies.append(elapsed_ms)
            statuses[status] = statuses.get(status, 0) + 1
    duration = time.perf_counter() - started
    return latencies, statuses, duration


def main() -> None:
    args = parse_args()
    base_urls = args.base_urls or [os.environ.get("METERLATCH_URL", "http://localhost:8080")]
    apis = [Api(url) for url in base_urls]
    for api in apis:
        health_status, health, _ = api.call("GET", "/actuator/health")
        if health_status != 200:
            raise SystemExit(f"health check failed for {api.base_url}: {health_status} {health}")

    project_key = setup_product(apis[0], args.quota, args.rate_limit)
    warmup_latencies, warmup_statuses, warmup_seconds = run_batch(
        apis, project_key, args.warmup, min(args.concurrency, args.warmup)
    )
    latencies, statuses, duration = run_batch(apis, project_key, args.requests, args.concurrency)

    print(f"measured_at: {datetime.now(timezone.utc).isoformat()}")
    print(f"base_urls: {', '.join(base_urls)}")
    print(f"replicas: {len(base_urls)}")
    print(f"machine: {platform.platform()}")
    print(f"processor: {platform.processor() or platform.machine()}")
    print(f"python: {platform.python_version()}")
    print(f"concurrency: {args.concurrency}")
    print(f"warmup_requests: {args.warmup}")
    print(f"warmup_seconds: {warmup_seconds:.3f}")
    print(f"warmup_statuses: {warmup_statuses}")
    print(f"measured_requests: {args.requests}")
    print(f"measured_seconds: {duration:.3f}")
    print(f"throughput_rps: {args.requests / duration:.2f}")
    print(f"statuses: {statuses}")
    print(f"latency_ms_min: {min(latencies):.2f}")
    print(f"latency_ms_p50: {percentile(latencies, 0.50):.2f}")
    print(f"latency_ms_p95: {percentile(latencies, 0.95):.2f}")
    print(f"latency_ms_p99: {percentile(latencies, 0.99):.2f}")
    print(f"latency_ms_max: {max(latencies):.2f}")
    print(f"latency_ms_mean: {statistics.fmean(latencies):.2f}")
    if warmup_latencies:
        print(f"warmup_p50_ms: {percentile(warmup_latencies, 0.50):.2f}")


if __name__ == "__main__":
    main()

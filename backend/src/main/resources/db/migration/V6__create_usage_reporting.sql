-- Daily totals and quota alerts for configured projects. Additive, and filled from existing usage.
CREATE TABLE metering.project_daily_usage (
    project_id  UUID   NOT NULL,
    customer_id UUID   NOT NULL,
    meter_id    UUID   NOT NULL,
    usage_day   DATE   NOT NULL,
    total_units BIGINT NOT NULL,
    event_count BIGINT NOT NULL,
    CONSTRAINT pk_project_daily_usage PRIMARY KEY (project_id, customer_id, meter_id, usage_day),
    CONSTRAINT fk_project_daily_customer FOREIGN KEY (project_id, customer_id)
        REFERENCES control.customers (project_id, id),
    CONSTRAINT fk_project_daily_meter FOREIGN KEY (project_id, meter_id)
        REFERENCES control.meters (project_id, id),
    CONSTRAINT ck_project_daily_totals CHECK (total_units >= 0 AND event_count >= 0)
);

CREATE INDEX idx_project_daily_meter ON metering.project_daily_usage (project_id, meter_id, usage_day);

INSERT INTO metering.project_daily_usage (project_id, customer_id, meter_id, usage_day, total_units, event_count)
SELECT project_id, customer_id, meter_id, (accepted_at AT TIME ZONE 'UTC')::date, SUM(units), COUNT(*)
FROM metering.project_usage_ledger
GROUP BY 1, 2, 3, 4;

CREATE TABLE metering.usage_alerts (
    id           UUID PRIMARY KEY,
    project_id   UUID        NOT NULL,
    customer_id  UUID        NOT NULL,
    meter_id     UUID        NOT NULL,
    period_start TIMESTAMPTZ NOT NULL,
    threshold    INTEGER     NOT NULL,
    used_units   BIGINT      NOT NULL,
    quota_limit  BIGINT      NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    read_at      TIMESTAMPTZ,
    CONSTRAINT uq_usage_alerts_threshold UNIQUE (project_id, customer_id, meter_id, period_start, threshold),
    CONSTRAINT fk_usage_alerts_customer FOREIGN KEY (project_id, customer_id)
        REFERENCES control.customers (project_id, id),
    CONSTRAINT fk_usage_alerts_meter FOREIGN KEY (project_id, meter_id)
        REFERENCES control.meters (project_id, id),
    CONSTRAINT ck_usage_alerts_threshold CHECK (threshold IN (80, 100))
);

CREATE INDEX idx_usage_alerts_project ON metering.usage_alerts (project_id, created_at DESC);

-- A customer already at the limit sends no more events, so their alerts have to be created here.
INSERT INTO metering.usage_alerts (
    id, project_id, customer_id, meter_id, period_start, threshold, used_units, quota_limit, created_at
)
SELECT gen_random_uuid(), p.project_id, p.customer_id, p.meter_id, p.period_start,
       t.threshold, p.total_units, b.quota_limit, p.last_processed_at
FROM metering.project_usage_projection p
JOIN admission.project_quota_buckets b USING (project_id, customer_id, meter_id, period_start)
CROSS JOIN (VALUES (80), (100)) AS t (threshold)
WHERE p.total_units * 100 >= b.quota_limit * t.threshold;

CREATE INDEX idx_project_decisions_recent ON admission.project_decisions (project_id, created_at DESC);

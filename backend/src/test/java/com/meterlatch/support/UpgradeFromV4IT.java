package com.meterlatch.support;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Upgrades a database that already holds version 1 usage, as every existing installation does. */
class UpgradeFromV4IT extends PostgresIntegrationTest {

    @Autowired
    private JdbcClient mainDatabase;

    @Test
    void existingUsageSurvivesTheEnforcementMigration() {
        mainDatabase.sql("CREATE DATABASE upgrade_from_v4").update();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/upgrade_from_v4"),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        );
        FluentConfiguration flyway = Flyway.configure()
                .dataSource(dataSource)
                .schemas("admission", "metering")
                .defaultSchema("admission")
                .createSchemas(true);
        flyway.target("4").load().migrate();
        JdbcClient jdbc = JdbcClient.create(dataSource);
        UUID tenantId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        jdbc.sql("INSERT INTO admission.tenants (id, name, api_key_hash, created_at) VALUES (:id, 'Old', 'hash', now())")
                .param("id", tenantId).update();
        jdbc.sql("""
                        INSERT INTO admission.outbox (
                            id, event_id, tenant_id, topic, partition_key, payload, state, next_attempt_at, created_at
                        ) VALUES (:id, :eventId, :tenantId, 'usage.accepted.v1', 'k', '{}'::jsonb, 'PENDING', now(), now())
                        """)
                .param("id", UUID.randomUUID()).param("eventId", eventId).param("tenantId", tenantId).update();

        flyway.target("5").load().migrate();
        insertCustomerAtTheLimit(jdbc);

        flyway.target("latest").load().migrate();

        assertThat(jdbc.sql("SELECT tenant_id FROM admission.outbox WHERE event_id = :id AND project_id IS NULL")
                .param("id", eventId).query(UUID.class).single()).isEqualTo(tenantId);
        assertThat(jdbc.sql("SELECT usage_day || ':' || total_units FROM metering.project_daily_usage ORDER BY 1")
                .query(String.class).list()).containsExactly("2026-12-01:4", "2026-12-02:6");
        assertThat(jdbc.sql("SELECT threshold FROM metering.usage_alerts ORDER BY 1").query(Integer.class).list())
                .containsExactly(80, 100);
        assertThatThrownBy(() -> jdbc.sql("UPDATE admission.outbox SET tenant_id = NULL").update())
                .as("a row must keep an owner").isInstanceOf(DataIntegrityViolationException.class);
    }

    /** Two events on two UTC days that use up a quota of 10. */
    private static void insertCustomerAtTheLimit(JdbcClient jdbc) {
        String ids = "'%s'::uuid".formatted(UUID.randomUUID());
        for (String statement : """
                INSERT INTO control.workspaces (id, name, type, created_at) VALUES (ID, 'W', 'STANDARD', now());
                INSERT INTO control.projects (id, workspace_id, slug, name, created_at) VALUES (ID, ID, 'p1', 'P', now());
                INSERT INTO control.meters (id, project_id, key, display_name, unit_label, created_at)
                VALUES (ID, ID, 'calls', 'Calls', 'calls', now());
                INSERT INTO control.plans (id, project_id, key, name, created_at) VALUES (ID, ID, 'free', 'Free', now());
                INSERT INTO control.plan_versions (id, project_id, plan_id, version, status, created_at)
                VALUES (ID, ID, ID, 1, 'DRAFT', now());
                INSERT INTO control.customers (id, project_id, external_id, created_at) VALUES (ID, ID, 'c-1', now());
                INSERT INTO admission.project_quota_buckets (project_id, customer_id, meter_id, period_start, period_end,
                    plan_version_id, quota_limit, used_units, updated_at)
                VALUES (ID, ID, ID, '2026-12-01Z', '2027-01-01Z', ID, 10, 10, now());
                INSERT INTO metering.project_usage_projection (project_id, customer_id, meter_id, period_start,
                    total_units, event_count, last_processed_at)
                VALUES (ID, ID, ID, '2026-12-01Z', 10, 2, now());
                INSERT INTO metering.project_usage_ledger (event_id, project_id, customer_id, meter_id, plan_version_id,
                    period_start, units, accepted_at, processed_at)
                VALUES (gen_random_uuid(), ID, ID, ID, ID, '2026-12-01Z', 4, '2026-12-01T23:59:59Z', now()),
                       (gen_random_uuid(), ID, ID, ID, ID, '2026-12-01Z', 6, '2026-12-02T00:00:00Z', now())
                """.replace("ID", ids).split(";")) {
            jdbc.sql(statement).update();
        }
    }
}

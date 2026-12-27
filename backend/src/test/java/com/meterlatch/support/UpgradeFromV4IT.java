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

        flyway.target("latest").load().migrate();

        assertThat(jdbc.sql("SELECT tenant_id FROM admission.outbox WHERE event_id = :id AND project_id IS NULL")
                .param("id", eventId).query(UUID.class).single()).isEqualTo(tenantId);
        assertThatThrownBy(() -> jdbc.sql("UPDATE admission.outbox SET tenant_id = NULL").update())
                .as("a row must keep an owner").isInstanceOf(DataIntegrityViolationException.class);
    }
}

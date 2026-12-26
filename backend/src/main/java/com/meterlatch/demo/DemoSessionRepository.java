package com.meterlatch.demo;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@DemoEnabled
public class DemoSessionRepository {

    private static final long SESSION_CREATION_LOCK = 7_301_226L;

    /** Child tables first, so foreign keys hold at every step. */
    private static final List<String> TENANT_TABLES = List.of(
            "metering.usage_ledger",
            "metering.usage_projection",
            "admission.reconciliation_actions",
            "admission.outbox",
            "admission.decisions",
            "admission.quota_buckets",
            "admission.tenant_plans",
            "admission.demo_sessions"
    );

    private final JdbcClient jdbcClient;

    public DemoSessionRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** Serializes session creation until commit, so the active-session cap cannot be raced. */
    public void lockSessionCreation() {
        jdbcClient.sql("SELECT pg_advisory_xact_lock(:key)")
                .param("key", SESSION_CREATION_LOCK)
                .query((rs, rowNum) -> true)
                .single();
    }

    public int countActive(Instant now) {
        return jdbcClient.sql("SELECT COUNT(*) FROM admission.tenants WHERE demo_expires_at > :now")
                .param("now", Timestamp.from(now))
                .query(Integer.class)
                .single();
    }

    public void insert(UUID tenantId, DemoScenario scenario, Instant createdAt) {
        jdbcClient.sql("""
                        INSERT INTO admission.demo_sessions (tenant_id, scenario, created_at)
                        VALUES (:tenantId, :scenario, :createdAt)
                        """)
                .param("tenantId", tenantId)
                .param("scenario", scenario.name())
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    public Optional<SessionRow> find(UUID tenantId) {
        return jdbcClient.sql("""
                        SELECT scenario, runs_used
                        FROM admission.demo_sessions
                        WHERE tenant_id = :tenantId
                        """)
                .param("tenantId", tenantId)
                .query((rs, rowNum) -> new SessionRow(
                        DemoScenario.valueOf(rs.getString("scenario")),
                        rs.getInt("runs_used")
                ))
                .optional();
    }

    public boolean claimRun(UUID tenantId, UUID runToken, int maxRuns, Instant now, Instant leaseUntil) {
        int updated = jdbcClient.sql("""
                        UPDATE admission.demo_sessions
                        SET runs_used = runs_used + 1,
                            run_token = :runToken,
                            run_lease_until = :leaseUntil
                        WHERE tenant_id = :tenantId
                          AND runs_used < :maxRuns
                          AND (run_lease_until IS NULL OR run_lease_until <= :now)
                        """)
                .param("runToken", runToken)
                .param("leaseUntil", Timestamp.from(leaseUntil))
                .param("tenantId", tenantId)
                .param("maxRuns", maxRuns)
                .param("now", Timestamp.from(now))
                .update();
        return updated == 1;
    }

    /** Frees the session for its next run. A refund also returns the attempt that was counted. */
    public void finishRun(UUID tenantId, UUID runToken, boolean refund) {
        jdbcClient.sql("""
                        UPDATE admission.demo_sessions
                        SET run_token = NULL,
                            run_lease_until = NULL,
                            runs_used = runs_used - :refund
                        WHERE tenant_id = :tenantId
                          AND run_token = :runToken
                        """)
                .param("refund", refund ? 1 : 0)
                .param("tenantId", tenantId)
                .param("runToken", runToken)
                .update();
    }

    /** Locks expired demo tenants. Real tenants have no expiry and can never match. */
    public List<UUID> lockExpired(Instant cutoff, int batchSize) {
        return jdbcClient.sql("""
                        SELECT id
                        FROM admission.tenants
                        WHERE demo_expires_at <= :cutoff
                        ORDER BY demo_expires_at
                        LIMIT :batchSize
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("cutoff", Timestamp.from(cutoff))
                .param("batchSize", batchSize)
                .query(UUID.class)
                .list();
    }

    public void deleteTenants(List<UUID> tenantIds) {
        for (String table : TENANT_TABLES) {
            jdbcClient.sql("DELETE FROM " + table + " WHERE tenant_id IN (:ids)")
                    .param("ids", tenantIds)
                    .update();
        }
        jdbcClient.sql("DELETE FROM admission.tenants WHERE id IN (:ids) AND demo_expires_at IS NOT NULL")
                .param("ids", tenantIds)
                .update();
    }

    public record SessionRow(DemoScenario scenario, int runsUsed) {
    }
}

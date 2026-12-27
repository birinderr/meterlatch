package com.meterlatch.guest;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@GuestEnabled
public class GuestRepository {

    private static final long CREATION_LOCK = 7_301_227L;

    /** Children first, so a foreign key is never left pointing at a deleted row. */
    private static final List<String> PROJECT_TABLES = List.of(
            "control.playground_attempts",
            "metering.usage_alerts",
            "metering.project_daily_usage",
            "metering.project_usage_projection",
            "metering.project_usage_ledger",
            "admission.outbox",
            "admission.project_decisions",
            "admission.project_quota_buckets",
            "control.customer_plan_assignments",
            "control.integration_keys",
            "control.plan_meter_limits",
            "control.plan_versions",
            "control.plans",
            "control.customers",
            "control.meters",
            "control.audit_log",
            "control.projects"
    );

    private final JdbcClient jdbcClient;

    public GuestRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** Serializes guest creation until commit, so the active-guest cap cannot be raced. */
    public void lockCreation() {
        jdbcClient.sql("SELECT pg_advisory_xact_lock(:key)")
                .param("key", CREATION_LOCK)
                .query((rs, rowNum) -> true)
                .single();
    }

    public int countActive(Instant now) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM control.workspaces
                        WHERE type = 'GUEST' AND expires_at > :now
                        """)
                .param("now", Timestamp.from(now))
                .query(Integer.class)
                .single();
    }

    public Optional<UUID> guestWorkspace(UUID userId, Instant now) {
        return jdbcClient.sql("""
                        SELECT g.workspace_id
                        FROM control.guest_users g
                        JOIN control.workspaces w ON w.id = g.workspace_id
                        WHERE g.user_id = :userId AND w.expires_at > :now
                        """)
                .param("userId", userId)
                .param("now", Timestamp.from(now))
                .query(UUID.class)
                .optional();
    }

    public GuestRow usageByWorkspace(UUID workspaceId) {
        return jdbcClient.sql("""
                        SELECT w.id, w.expires_at, u.runs_used, u.attempts_used
                        FROM control.workspaces w
                        JOIN control.guest_usage u ON u.workspace_id = w.id
                        WHERE w.id = :id
                        """)
                .param("id", workspaceId)
                .query((rs, rowNum) -> new GuestRow(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("expires_at").toInstant(),
                        rs.getInt("runs_used"),
                        rs.getInt("attempts_used")
                ))
                .optional()
                .orElse(null);
    }

    /** Holds an event back so a visitor can watch the records catch up, then let it through. */
    public void hold(UUID workspaceId, UUID eventId, Instant until) {
        jdbcClient.sql("""
                        UPDATE admission.outbox
                        SET next_attempt_at = :until
                        WHERE event_id = :eventId
                          AND state = 'PENDING'
                          AND project_id IN (SELECT id FROM control.projects WHERE workspace_id = :workspaceId)
                        """)
                .param("until", Timestamp.from(until))
                .param("eventId", eventId)
                .param("workspaceId", workspaceId)
                .update();
    }

    public Optional<GuestRow> usage(UUID userId) {
        return jdbcClient.sql("""
                        SELECT w.id, w.expires_at, u.runs_used, u.attempts_used
                        FROM control.guest_users g
                        JOIN control.workspaces w ON w.id = g.workspace_id
                        JOIN control.guest_usage u ON u.workspace_id = w.id
                        WHERE g.user_id = :userId
                        """)
                .param("userId", userId)
                .query((rs, rowNum) -> new GuestRow(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("expires_at").toInstant(),
                        rs.getInt("runs_used"),
                        rs.getInt("attempts_used")
                ))
                .optional();
    }

    /** Returns false when the visitor has used up their runs or requests. */
    public boolean claim(UUID workspaceId, int runs, int attempts, int maxRuns, int maxAttempts) {
        return jdbcClient.sql("""
                        UPDATE control.guest_usage
                        SET runs_used = runs_used + :runs,
                            attempts_used = attempts_used + :attempts
                        WHERE workspace_id = :workspaceId
                          AND runs_used + :runs <= :maxRuns
                          AND attempts_used + :attempts <= :maxAttempts
                        """)
                .param("runs", runs)
                .param("attempts", attempts)
                .param("maxRuns", maxRuns)
                .param("maxAttempts", maxAttempts)
                .param("workspaceId", workspaceId)
                .update() == 1;
    }

    public void insertGuest(
            UUID userId,
            UUID workspaceId,
            String email,
            String passwordHash,
            String tokenHash,
            UUID sessionId,
            Instant now,
            Instant expiresAt
    ) {
        jdbcClient.sql("""
                        INSERT INTO control.users (id, email, password_hash, status, created_at)
                        VALUES (:id, :email, :hash, 'ACTIVE', :now)
                        """)
                .param("id", userId)
                .param("email", email)
                .param("hash", passwordHash)
                .param("now", Timestamp.from(now))
                .update();
        jdbcClient.sql("""
                        INSERT INTO control.sessions (id, user_id, token_hash, created_at, expires_at)
                        VALUES (:id, :userId, :hash, :now, :expiresAt)
                        """)
                .param("id", sessionId)
                .param("userId", userId)
                .param("hash", tokenHash)
                .param("now", Timestamp.from(now))
                .param("expiresAt", Timestamp.from(expiresAt))
                .update();
        jdbcClient.sql("""
                        INSERT INTO control.workspaces (id, name, type, expires_at, created_at)
                        VALUES (:id, 'Guest workspace', 'GUEST', :expiresAt, :now)
                        """)
                .param("id", workspaceId)
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("now", Timestamp.from(now))
                .update();
        jdbcClient.sql("""
                        INSERT INTO control.workspace_memberships (workspace_id, user_id, role, created_at)
                        VALUES (:workspaceId, :userId, 'OWNER', :now)
                        """)
                .param("workspaceId", workspaceId)
                .param("userId", userId)
                .param("now", Timestamp.from(now))
                .update();
        jdbcClient.sql("""
                        INSERT INTO control.guest_users (user_id, workspace_id, created_at)
                        VALUES (:userId, :workspaceId, :now)
                        """)
                .param("userId", userId)
                .param("workspaceId", workspaceId)
                .param("now", Timestamp.from(now))
                .update();
    }

    public void startUsage(UUID workspaceId, UUID playgroundKeyId) {
        jdbcClient.sql("""
                        INSERT INTO control.guest_usage (workspace_id, playground_key_id)
                        VALUES (:workspaceId, :keyId)
                        """)
                .param("workspaceId", workspaceId)
                .param("keyId", playgroundKeyId)
                .update();
    }

    public Optional<UUID> playgroundKey(UUID workspaceId) {
        return jdbcClient.sql("SELECT playground_key_id FROM control.guest_usage WHERE workspace_id = :id")
                .param("id", workspaceId)
                .query(UUID.class)
                .optional();
    }

    public boolean isGuestUser(UUID userId) {
        return jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM control.guest_users WHERE user_id = :id)")
                .param("id", userId)
                .query(Boolean.class)
                .single();
    }

    public boolean isGuest(UUID workspaceId) {
        return jdbcClient.sql("SELECT type = 'GUEST' FROM control.workspaces WHERE id = :id")
                .param("id", workspaceId)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    /** An active key that may admit. The secret is not needed, and is never returned. */
    public Optional<UUID> admitKey(UUID projectId, Instant now) {
        return jdbcClient.sql("""
                        SELECT id FROM control.integration_keys
                        WHERE project_id = :projectId
                          AND can_admit
                          AND revoked_at IS NULL
                          AND (expires_at IS NULL OR expires_at > :now)
                        ORDER BY created_at, id
                        LIMIT 1
                        """)
                .param("projectId", projectId)
                .param("now", Timestamp.from(now))
                .query(UUID.class)
                .optional();
    }

    public void insertAttempt(AttemptRow row, UUID projectId) {
        jdbcClient.sql("""
                        INSERT INTO control.playground_attempts (
                            id, workspace_id, project_id, run_id, sequence, operation_id, customer_id, meter_key, units,
                            http_status, code, decision_id, event_id, replayed, duration_ms, retry_after, created_at
                        ) VALUES (
                            :id, :workspaceId, :projectId, :runId, :sequence, :operationId, :customerId, :meterKey, :units,
                            :status, :code, :decisionId, :eventId, :replayed, :duration, :retryAfter, :createdAt
                        )
                        """)
                .param("id", row.id())
                .param("workspaceId", row.workspaceId())
                .param("projectId", projectId)
                .param("runId", row.runId())
                .param("sequence", row.sequence())
                .param("operationId", row.operationId())
                .param("customerId", row.customerId())
                .param("meterKey", row.meterKey())
                .param("units", row.units())
                .param("status", row.httpStatus())
                .param("code", row.code())
                .param("decisionId", row.decisionId())
                .param("eventId", row.eventId())
                .param("replayed", row.replayed())
                .param("duration", row.durationMs())
                .param("retryAfter", row.retryAfter())
                .param("createdAt", Timestamp.from(row.createdAt()))
                .update();
    }

    public Optional<AttemptRow> attempt(UUID workspaceId, UUID attemptId) {
        return jdbcClient.sql(ATTEMPT + "WHERE id = :id AND workspace_id = :workspaceId")
                .param("id", attemptId)
                .param("workspaceId", workspaceId)
                .query(GuestRepository::mapAttempt)
                .optional();
    }

    public List<AttemptRow> recent(UUID workspaceId, UUID projectId, int limit) {
        return jdbcClient.sql(ATTEMPT + """
                        WHERE workspace_id = :workspaceId AND project_id = :projectId
                        ORDER BY created_at DESC, sequence LIMIT :limit
                        """)
                .param("workspaceId", workspaceId)
                .param("projectId", projectId)
                .param("limit", limit)
                .query(GuestRepository::mapAttempt)
                .list();
    }

    /** True when the event belongs to this workspace and is still being held back. */
    public boolean held(UUID workspaceId, UUID eventId, Instant now) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM admission.outbox
                            WHERE project_id IN (SELECT id FROM control.projects WHERE workspace_id = :workspaceId)
                              AND event_id = :eventId AND state = 'PENDING' AND next_attempt_at > :now
                        )
                        """)
                .param("workspaceId", workspaceId)
                .param("eventId", eventId)
                .param("now", Timestamp.from(now))
                .query(Boolean.class)
                .single();
    }

    /** Makes a held event publishable now. Returns false when nothing was being held. */
    public boolean release(UUID workspaceId, UUID eventId, Instant now) {
        return jdbcClient.sql("""
                        UPDATE admission.outbox
                        SET next_attempt_at = :now
                        WHERE event_id = :eventId
                          AND state = 'PENDING'
                          AND next_attempt_at > :now
                          AND project_id IN (SELECT id FROM control.projects WHERE workspace_id = :workspaceId)
                        """)
                .param("now", Timestamp.from(now))
                .param("eventId", eventId)
                .param("workspaceId", workspaceId)
                .update() > 0;
    }

    /** Locks guest workspaces whose grace period has passed. Real workspaces can never match. */
    public List<UUID> lockExpired(Instant cutoff, int batchSize) {
        return jdbcClient.sql("""
                        SELECT id
                        FROM control.workspaces
                        WHERE type = 'GUEST' AND expires_at <= :cutoff
                        ORDER BY expires_at
                        LIMIT :batchSize
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("cutoff", Timestamp.from(cutoff))
                .param("batchSize", batchSize)
                .query(UUID.class)
                .list();
    }

    public void deleteWorkspace(UUID workspaceId) {
        List<UUID> projects = jdbcClient.sql("SELECT id FROM control.projects WHERE workspace_id = :id")
                .param("id", workspaceId)
                .query(UUID.class)
                .list();
        for (String table : PROJECT_TABLES) {
            if (table.endsWith("playground_attempts") || table.endsWith("audit_log")
                    || table.endsWith("projects")) {
                jdbcClient.sql("DELETE FROM " + table + " WHERE workspace_id = :id")
                        .param("id", workspaceId)
                        .update();
            } else if (!projects.isEmpty()) {
                jdbcClient.sql("DELETE FROM " + table + " WHERE project_id IN (:ids)")
                        .param("ids", projects)
                        .update();
            }
        }
        List<UUID> users = jdbcClient.sql("SELECT user_id FROM control.guest_users WHERE workspace_id = :id")
                .param("id", workspaceId)
                .query(UUID.class)
                .list();
        jdbcClient.sql("DELETE FROM control.guest_users WHERE workspace_id = :id").param("id", workspaceId).update();
        jdbcClient.sql("DELETE FROM control.guest_usage WHERE workspace_id = :id").param("id", workspaceId).update();
        if (!users.isEmpty()) {
            jdbcClient.sql("DELETE FROM control.sessions WHERE user_id IN (:ids)").param("ids", users).update();
        }
        jdbcClient.sql("DELETE FROM control.workspace_memberships WHERE workspace_id = :id")
                .param("id", workspaceId)
                .update();
        jdbcClient.sql("DELETE FROM control.workspaces WHERE id = :id AND type = 'GUEST'")
                .param("id", workspaceId)
                .update();
        if (!users.isEmpty()) {
            jdbcClient.sql("DELETE FROM control.users WHERE id IN (:ids)").param("ids", users).update();
        }
    }

    private static final String ATTEMPT = """
            SELECT id, workspace_id, run_id, sequence, operation_id, customer_id, meter_key, units,
                   http_status, code, decision_id, event_id, replayed, duration_ms, retry_after, created_at
            FROM control.playground_attempts
            """;

    private static AttemptRow mapAttempt(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new AttemptRow(
                rs.getObject("id", UUID.class),
                rs.getObject("workspace_id", UUID.class),
                rs.getObject("run_id", UUID.class),
                rs.getInt("sequence"),
                rs.getString("operation_id"),
                rs.getString("customer_id"),
                rs.getString("meter_key"),
                rs.getInt("units"),
                (Integer) rs.getObject("http_status"),
                rs.getString("code"),
                rs.getObject("decision_id", UUID.class),
                rs.getObject("event_id", UUID.class),
                rs.getBoolean("replayed"),
                (Integer) rs.getObject("duration_ms"),
                (Integer) rs.getObject("retry_after"),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    public record GuestRow(UUID workspaceId, Instant expiresAt, int runsUsed, int attemptsUsed) {
    }

    public record AttemptRow(
            UUID id, UUID workspaceId, UUID runId, int sequence, String operationId, String customerId,
            String meterKey, int units, Integer httpStatus, String code, UUID decisionId, UUID eventId,
            boolean replayed, Integer durationMs, Integer retryAfter, Instant createdAt
    ) {
    }
}

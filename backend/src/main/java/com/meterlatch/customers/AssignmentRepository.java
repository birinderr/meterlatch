package com.meterlatch.customers;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class AssignmentRepository {

    private final JdbcClient jdbcClient;

    public AssignmentRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** Newest period first. */
    public List<AssignmentRow> find(UUID projectId, UUID customerId) {
        return jdbcClient.sql("""
                        SELECT a.id, a.plan_version_id, p.id AS plan_id, p.name, v.version,
                               a.effective_period_start, a.assigned_at
                        FROM control.customer_plan_assignments a
                        JOIN control.plan_versions v ON v.id = a.plan_version_id
                        JOIN control.plans p ON p.id = v.plan_id
                        WHERE a.project_id = :projectId AND a.customer_id = :customerId
                        ORDER BY a.effective_period_start DESC
                        """)
                .param("projectId", projectId)
                .param("customerId", customerId)
                .query((rs, rowNum) -> new AssignmentRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("plan_id", UUID.class),
                        rs.getObject("plan_version_id", UUID.class),
                        rs.getString("name"),
                        rs.getInt("version"),
                        rs.getTimestamp("effective_period_start").toInstant(),
                        rs.getTimestamp("assigned_at").toInstant()
                ))
                .list();
    }

    public void insert(
            UUID id, UUID projectId, UUID customerId, UUID versionId, Instant periodStart, Instant assignedAt
    ) {
        jdbcClient.sql("""
                        INSERT INTO control.customer_plan_assignments (
                            id, project_id, customer_id, plan_version_id, effective_period_start, assigned_at
                        ) VALUES (:id, :projectId, :customerId, :versionId, :periodStart, :assignedAt)
                        """)
                .param("id", id)
                .param("projectId", projectId)
                .param("customerId", customerId)
                .param("versionId", versionId)
                .param("periodStart", Timestamp.from(periodStart))
                .param("assignedAt", Timestamp.from(assignedAt))
                .update();
    }

    /** Only for a month that has not started, so no usage can already depend on it. */
    public void deleteScheduled(UUID projectId, UUID customerId, Instant futurePeriodStart) {
        jdbcClient.sql("""
                        DELETE FROM control.customer_plan_assignments
                        WHERE project_id = :projectId AND customer_id = :customerId
                          AND effective_period_start = :periodStart
                        """)
                .param("projectId", projectId)
                .param("customerId", customerId)
                .param("periodStart", Timestamp.from(futurePeriodStart))
                .update();
    }

    public record AssignmentRow(
            UUID id,
            UUID planId,
            UUID planVersionId,
            String planName,
            int version,
            Instant effectivePeriodStart,
            Instant assignedAt
    ) {
    }
}

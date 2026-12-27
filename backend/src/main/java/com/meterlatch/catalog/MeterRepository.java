package com.meterlatch.catalog;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.meterlatch.common.Paging;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class MeterRepository {

    private static final String SELECT = """
            SELECT m.id, m.key, m.display_name, m.unit_label, m.status, m.created_at,
                   ARRAY(
                       SELECT DISTINCT p.name
                       FROM control.plan_meter_limits l
                       JOIN control.plan_versions v ON v.id = l.plan_version_id
                       JOIN control.plans p ON p.id = v.plan_id
                       WHERE l.project_id = m.project_id AND l.meter_id = m.id
                       ORDER BY p.name
                   ) AS plan_names
            FROM control.meters m
            """;

    private final JdbcClient jdbcClient;

    public MeterRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public int count(UUID projectId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM control.meters WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
    }

    /** Returns false when the key is taken in this project. */
    public boolean insert(
            UUID id, UUID projectId, String key, String displayName, String unitLabel, Instant createdAt
    ) {
        return jdbcClient.sql("""
                        INSERT INTO control.meters (
                            id, project_id, key, display_name, unit_label, status, created_at
                        ) VALUES (:id, :projectId, :key, :displayName, :unitLabel, 'ACTIVE', :createdAt)
                        ON CONFLICT (project_id, key) DO NOTHING
                        """)
                .param("id", id)
                .param("projectId", projectId)
                .param("key", key)
                .param("displayName", displayName)
                .param("unitLabel", unitLabel)
                .param("createdAt", Timestamp.from(createdAt))
                .update() == 1;
    }

    public List<MeterView> list(UUID projectId, Paging paging) {
        return jdbcClient.sql(SELECT + """
                        WHERE m.project_id = :projectId
                        ORDER BY m.created_at, m.id
                        LIMIT :size OFFSET :offset
                        """)
                .param("projectId", projectId)
                .param("size", paging.size())
                .param("offset", paging.offset())
                .query(MeterRepository::map)
                .list();
    }

    public Optional<MeterView> find(UUID projectId, UUID meterId) {
        return jdbcClient.sql(SELECT + "WHERE m.project_id = :projectId AND m.id = :id")
                .param("projectId", projectId)
                .param("id", meterId)
                .query(MeterRepository::map)
                .optional();
    }

    public Optional<MeterView> findByKey(UUID projectId, String key) {
        return jdbcClient.sql(SELECT + "WHERE m.project_id = :projectId AND m.key = :key")
                .param("projectId", projectId)
                .param("key", key)
                .query(MeterRepository::map)
                .optional();
    }

    public void update(UUID projectId, UUID meterId, String displayName, String unitLabel, String status) {
        jdbcClient.sql("""
                        UPDATE control.meters
                        SET display_name = :displayName, unit_label = :unitLabel, status = :status
                        WHERE project_id = :projectId AND id = :id
                        """)
                .param("displayName", displayName)
                .param("unitLabel", unitLabel)
                .param("status", status)
                .param("projectId", projectId)
                .param("id", meterId)
                .update();
    }

    /** True when a customer's plan for this month, or one scheduled for later, includes the meter. */
    public boolean isAssigned(UUID projectId, UUID meterId, Instant periodStart) {
        return jdbcClient.sql("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM control.plan_meter_limits l
                            JOIN control.customer_plan_assignments a
                              ON a.project_id = l.project_id AND a.plan_version_id = l.plan_version_id
                            WHERE l.project_id = :projectId
                              AND l.meter_id = :meterId
                              AND NOT EXISTS (
                                  SELECT 1
                                  FROM control.customer_plan_assignments newer
                                  WHERE newer.customer_id = a.customer_id
                                    AND newer.effective_period_start > a.effective_period_start
                                    AND newer.effective_period_start <= :periodStart
                              )
                        )
                        """)
                .param("projectId", projectId)
                .param("meterId", meterId)
                .param("periodStart", Timestamp.from(periodStart))
                .query(Boolean.class)
                .single();
    }

    private static MeterView map(ResultSet rs, int rowNum) throws SQLException {
        return new MeterView(
                rs.getObject("id", UUID.class),
                rs.getString("key"),
                rs.getString("display_name"),
                rs.getString("unit_label"),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(),
                List.of((String[]) rs.getArray("plan_names").getArray())
        );
    }

    public record MeterView(
            UUID id,
            String key,
            String displayName,
            String unitLabel,
            String status,
            Instant createdAt,
            List<String> usedByPlans
    ) {
        @JsonIgnore
        public boolean active() {
            return "ACTIVE".equals(status);
        }
    }
}

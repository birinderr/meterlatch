package com.meterlatch.reporting;

import com.meterlatch.common.Paging;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class AlertRepository {

    private final JdbcClient jdbcClient;

    public AlertRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public long count(UUID projectId, boolean unreadOnly) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM metering.usage_alerts
                        WHERE project_id = :projectId AND (NOT :unreadOnly OR read_at IS NULL)
                        """)
                .param("projectId", projectId)
                .param("unreadOnly", unreadOnly)
                .query(Long.class)
                .single();
    }

    /** Newest first. */
    public List<AlertView> list(UUID projectId, boolean unreadOnly, Paging paging) {
        return jdbcClient.sql("""
                        SELECT a.id, c.external_id, m.display_name, m.unit_label, a.period_start, a.threshold,
                               a.used_units, a.quota_limit, a.created_at, a.read_at IS NOT NULL AS seen
                        FROM metering.usage_alerts a
                        JOIN control.customers c ON c.id = a.customer_id
                        JOIN control.meters m ON m.id = a.meter_id
                        WHERE a.project_id = :projectId AND (NOT :unreadOnly OR a.read_at IS NULL)
                        ORDER BY a.created_at DESC, a.threshold DESC, a.id
                        LIMIT :size OFFSET :offset
                        """)
                .param("projectId", projectId)
                .param("unreadOnly", unreadOnly)
                .param("size", paging.size())
                .param("offset", paging.offset())
                .query((rs, rowNum) -> new AlertView(
                        rs.getObject("id", UUID.class),
                        rs.getString("external_id"),
                        rs.getString("display_name"),
                        rs.getString("unit_label"),
                        rs.getTimestamp("period_start").toInstant(),
                        rs.getInt("threshold"),
                        rs.getLong("used_units"),
                        rs.getLong("quota_limit"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getBoolean("seen")
                ))
                .list();
    }

    /** Returns false when the project has no such alert. Reading it again keeps the first time. */
    public boolean markRead(UUID projectId, UUID alertId, Instant now) {
        return jdbcClient.sql("""
                        UPDATE metering.usage_alerts SET read_at = COALESCE(read_at, :now)
                        WHERE project_id = :projectId AND id = :id
                        """)
                .param("now", Timestamp.from(now))
                .param("projectId", projectId)
                .param("id", alertId)
                .update() == 1;
    }

    /** {@code usedUnits} is the total when the alert was created, not the current one. */
    public record AlertView(
            UUID id, String customerId, String meterName, String unitLabel, Instant periodStart, int threshold,
            long usedUnits, long quotaLimit, Instant createdAt, boolean read
    ) {
    }
}

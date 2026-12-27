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
public class PlanCatalogRepository {

    private static final String SELECT_PLAN = """
            SELECT p.id, p.key, p.name, p.status, p.created_at,
                   (SELECT MAX(v.version) FROM control.plan_versions v
                    WHERE v.plan_id = p.id AND v.status = 'PUBLISHED') AS published_version,
                   (SELECT v.id FROM control.plan_versions v
                    WHERE v.plan_id = p.id AND v.status = 'PUBLISHED'
                    ORDER BY v.version DESC LIMIT 1) AS published_version_id,
                   (SELECT MAX(v.version) FROM control.plan_versions v
                    WHERE v.plan_id = p.id AND v.status = 'DRAFT') AS draft_version
            FROM control.plans p
            """;

    private static final String SELECT_VERSION = """
            SELECT id, plan_id, version, status, created_at, published_at
            FROM control.plan_versions
            """;

    private final JdbcClient jdbcClient;

    public PlanCatalogRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public int countPlans(UUID projectId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM control.plans WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
    }

    /** Returns false when the key is taken in this project. */
    public boolean insertPlan(UUID id, UUID projectId, String key, String name, Instant createdAt) {
        return jdbcClient.sql("""
                        INSERT INTO control.plans (id, project_id, key, name, status, created_at)
                        VALUES (:id, :projectId, :key, :name, 'ACTIVE', :createdAt)
                        ON CONFLICT (project_id, key) DO NOTHING
                        """)
                .param("id", id)
                .param("projectId", projectId)
                .param("key", key)
                .param("name", name)
                .param("createdAt", Timestamp.from(createdAt))
                .update() == 1;
    }

    public List<PlanSummary> listPlans(UUID projectId, Paging paging) {
        return jdbcClient.sql(SELECT_PLAN + """
                        WHERE p.project_id = :projectId
                        ORDER BY p.created_at, p.id
                        LIMIT :size OFFSET :offset
                        """)
                .param("projectId", projectId)
                .param("size", paging.size())
                .param("offset", paging.offset())
                .query(PlanCatalogRepository::mapPlan)
                .list();
    }

    public Optional<PlanSummary> findPlan(UUID projectId, UUID planId) {
        return jdbcClient.sql(SELECT_PLAN + "WHERE p.project_id = :projectId AND p.id = :id")
                .param("projectId", projectId)
                .param("id", planId)
                .query(PlanCatalogRepository::mapPlan)
                .optional();
    }

    public void updatePlan(UUID projectId, UUID planId, String name, String status) {
        jdbcClient.sql("""
                        UPDATE control.plans SET name = :name, status = :status
                        WHERE project_id = :projectId AND id = :id
                        """)
                .param("name", name)
                .param("status", status)
                .param("projectId", projectId)
                .param("id", planId)
                .update();
    }

    public void insertDraft(UUID id, UUID projectId, UUID planId, int version, Instant createdAt) {
        jdbcClient.sql("""
                        INSERT INTO control.plan_versions (id, project_id, plan_id, version, status, created_at)
                        VALUES (:id, :projectId, :planId, :version, 'DRAFT', :createdAt)
                        """)
                .param("id", id)
                .param("projectId", projectId)
                .param("planId", planId)
                .param("version", version)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    /** Newest first. */
    public List<VersionRow> findVersions(UUID projectId, UUID planId) {
        return jdbcClient.sql(SELECT_VERSION + """
                        WHERE project_id = :projectId AND plan_id = :planId
                        ORDER BY version DESC
                        """)
                .param("projectId", projectId)
                .param("planId", planId)
                .query(PlanCatalogRepository::mapVersion)
                .list();
    }

    public Optional<VersionRow> findVersion(UUID projectId, UUID versionId) {
        return jdbcClient.sql(SELECT_VERSION + "WHERE project_id = :projectId AND id = :id")
                .param("projectId", projectId)
                .param("id", versionId)
                .query(PlanCatalogRepository::mapVersion)
                .optional();
    }

    /** Only ever moves a draft forward; there is no way back to DRAFT. */
    public boolean publish(UUID projectId, UUID versionId, Instant publishedAt) {
        return jdbcClient.sql("""
                        UPDATE control.plan_versions
                        SET status = 'PUBLISHED', published_at = :publishedAt
                        WHERE project_id = :projectId AND id = :id AND status = 'DRAFT'
                        """)
                .param("publishedAt", Timestamp.from(publishedAt))
                .param("projectId", projectId)
                .param("id", versionId)
                .update() == 1;
    }

    public List<LimitRow> findLimits(UUID projectId, UUID versionId) {
        return jdbcClient.sql("""
                        SELECT l.meter_id, m.key, m.display_name, m.unit_label, m.status,
                               l.monthly_quota, l.rate_limit_requests, l.rate_window_seconds
                        FROM control.plan_meter_limits l
                        JOIN control.meters m ON m.project_id = l.project_id AND m.id = l.meter_id
                        WHERE l.project_id = :projectId AND l.plan_version_id = :versionId
                        ORDER BY m.key
                        """)
                .param("projectId", projectId)
                .param("versionId", versionId)
                .query(PlanCatalogRepository::mapLimit)
                .list();
    }

    public void deleteDraftLimits(UUID projectId, UUID versionId) {
        jdbcClient.sql("""
                        DELETE FROM control.plan_meter_limits l
                        USING control.plan_versions v
                        WHERE v.id = l.plan_version_id AND v.status = 'DRAFT'
                          AND l.project_id = :projectId AND l.plan_version_id = :versionId
                        """)
                .param("projectId", projectId)
                .param("versionId", versionId)
                .update();
    }

    public void insertLimit(
            UUID projectId, UUID versionId, UUID meterId, long monthlyQuota, int rateRequests, int rateWindowSeconds
    ) {
        jdbcClient.sql("""
                        INSERT INTO control.plan_meter_limits (
                            project_id, plan_version_id, meter_id,
                            monthly_quota, rate_limit_requests, rate_window_seconds
                        ) VALUES (:projectId, :versionId, :meterId, :quota, :rateRequests, :rateWindow)
                        """)
                .param("projectId", projectId)
                .param("versionId", versionId)
                .param("meterId", meterId)
                .param("quota", monthlyQuota)
                .param("rateRequests", rateRequests)
                .param("rateWindow", rateWindowSeconds)
                .update();
    }

    private static PlanSummary mapPlan(ResultSet rs, int rowNum) throws SQLException {
        return new PlanSummary(
                rs.getObject("id", UUID.class),
                rs.getString("key"),
                rs.getString("name"),
                rs.getString("status"),
                rs.getObject("published_version", Integer.class),
                rs.getObject("published_version_id", UUID.class),
                rs.getObject("draft_version", Integer.class),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    private static VersionRow mapVersion(ResultSet rs, int rowNum) throws SQLException {
        Timestamp publishedAt = rs.getTimestamp("published_at");
        return new VersionRow(
                rs.getObject("id", UUID.class),
                rs.getObject("plan_id", UUID.class),
                rs.getInt("version"),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(),
                publishedAt == null ? null : publishedAt.toInstant()
        );
    }

    private static LimitRow mapLimit(ResultSet rs, int rowNum) throws SQLException {
        return new LimitRow(
                rs.getObject("meter_id", UUID.class),
                rs.getString("key"),
                rs.getString("display_name"),
                rs.getString("unit_label"),
                "ACTIVE".equals(rs.getString("status")),
                rs.getLong("monthly_quota"),
                rs.getInt("rate_limit_requests"),
                rs.getInt("rate_window_seconds")
        );
    }

    public record PlanSummary(
            UUID id,
            String key,
            String name,
            String status,
            Integer publishedVersion,
            UUID publishedVersionId,
            Integer draftVersion,
            Instant createdAt
    ) {
        @JsonIgnore
        public boolean active() {
            return "ACTIVE".equals(status);
        }
    }

    public record VersionRow(
            UUID id, UUID planId, int version, String status, Instant createdAt, Instant publishedAt
    ) {
        public boolean draft() {
            return "DRAFT".equals(status);
        }
    }

    public record LimitRow(
            UUID meterId,
            String meterKey,
            String meterName,
            String unitLabel,
            boolean meterActive,
            long monthlyQuota,
            int rateLimitRequests,
            int rateWindowSeconds
    ) {
    }
}

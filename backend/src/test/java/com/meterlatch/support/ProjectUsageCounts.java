package com.meterlatch.support;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

/** What the database holds for one project, read directly rather than through the API. */
public record ProjectUsageCounts(long used, long accepted, long refused, long unfinished, long outbox) {

    public static ProjectUsageCounts of(JdbcClient jdbc, String projectPath) {
        UUID projectId = projectId(projectPath);
        String decisions = "SELECT COUNT(*) FROM admission.project_decisions WHERE project_id = :id AND status = ";
        return new ProjectUsageCounts(
                number(jdbc, "SELECT COALESCE(SUM(used_units), 0) FROM admission.project_quota_buckets "
                        + "WHERE project_id = :id", projectId),
                number(jdbc, decisions + "'ACCEPTED'", projectId),
                number(jdbc, decisions + "'QUOTA_EXCEEDED'", projectId),
                number(jdbc, decisions + "'IN_PROGRESS'", projectId),
                number(jdbc, "SELECT COUNT(*) FROM admission.outbox WHERE project_id = :id", projectId)
        );
    }

    public static UUID projectId(String projectPath) {
        return UUID.fromString(projectPath.substring(projectPath.lastIndexOf('/') + 1));
    }

    private static long number(JdbcClient jdbc, String sql, UUID projectId) {
        return jdbc.sql(sql).param("id", projectId).query(Long.class).single();
    }
}

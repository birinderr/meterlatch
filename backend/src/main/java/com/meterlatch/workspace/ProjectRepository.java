package com.meterlatch.workspace;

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
public class ProjectRepository {

    private static final String SELECT = """
            SELECT id, workspace_id, slug, name, status, created_at
            FROM control.projects
            """;

    private final JdbcClient jdbcClient;

    public ProjectRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public int count(UUID workspaceId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM control.projects WHERE workspace_id = :workspaceId")
                .param("workspaceId", workspaceId)
                .query(Integer.class)
                .single();
    }

    /** Returns false when the slug is taken in this workspace. */
    public boolean insert(UUID id, UUID workspaceId, String slug, String name, Instant createdAt) {
        return jdbcClient.sql("""
                        INSERT INTO control.projects (id, workspace_id, slug, name, status, created_at)
                        VALUES (:id, :workspaceId, :slug, :name, 'ACTIVE', :createdAt)
                        ON CONFLICT (workspace_id, slug) DO NOTHING
                        """)
                .param("id", id)
                .param("workspaceId", workspaceId)
                .param("slug", slug)
                .param("name", name)
                .param("createdAt", Timestamp.from(createdAt))
                .update() == 1;
    }

    public List<ProjectView> list(UUID workspaceId, Paging paging) {
        return jdbcClient.sql(SELECT + """
                        WHERE workspace_id = :workspaceId
                        ORDER BY created_at, id
                        LIMIT :size OFFSET :offset
                        """)
                .param("workspaceId", workspaceId)
                .param("size", paging.size())
                .param("offset", paging.offset())
                .query(ProjectRepository::map)
                .list();
    }

    public Optional<ProjectView> find(UUID workspaceId, UUID projectId) {
        return find(workspaceId, projectId, "");
    }

    /** NO KEY, so usage rows that refer to the project can still be written while it is held. */
    public Optional<ProjectView> lock(UUID workspaceId, UUID projectId) {
        return find(workspaceId, projectId, " FOR NO KEY UPDATE");
    }

    public void update(UUID projectId, String name, String status) {
        jdbcClient.sql("UPDATE control.projects SET name = :name, status = :status WHERE id = :id")
                .param("name", name)
                .param("status", status)
                .param("id", projectId)
                .update();
    }

    private Optional<ProjectView> find(UUID workspaceId, UUID projectId, String suffix) {
        return jdbcClient.sql(SELECT + "WHERE workspace_id = :workspaceId AND id = :id" + suffix)
                .param("workspaceId", workspaceId)
                .param("id", projectId)
                .query(ProjectRepository::map)
                .optional();
    }

    private static ProjectView map(ResultSet rs, int rowNum) throws SQLException {
        return new ProjectView(
                rs.getObject("id", UUID.class),
                rs.getObject("workspace_id", UUID.class),
                rs.getString("slug"),
                rs.getString("name"),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    public record ProjectView(UUID id, UUID workspaceId, String slug, String name, String status, Instant createdAt) {
        @JsonIgnore
        public boolean active() {
            return "ACTIVE".equals(status);
        }
    }
}

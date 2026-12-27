package com.meterlatch.workspace;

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
public class WorkspaceRepository {

    private final JdbcClient jdbcClient;

    public WorkspaceRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** Serializes one user's workspace creation, so the per-user cap cannot be raced. */
    public int lockUserAndCountOwned(UUID userId) {
        jdbcClient.sql("SELECT id FROM control.users WHERE id = :id FOR UPDATE")
                .param("id", userId)
                .query(UUID.class)
                .single();
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM control.workspace_memberships
                        WHERE user_id = :userId AND role = 'OWNER'
                        """)
                .param("userId", userId)
                .query(Integer.class)
                .single();
    }

    public void insertOwned(UUID id, String name, UUID ownerId, Instant createdAt) {
        jdbcClient.sql("""
                        INSERT INTO control.workspaces (id, name, type, created_at)
                        VALUES (:id, :name, 'STANDARD', :createdAt)
                        """)
                .param("id", id)
                .param("name", name)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
        jdbcClient.sql("""
                        INSERT INTO control.workspace_memberships (workspace_id, user_id, role, created_at)
                        VALUES (:workspaceId, :userId, 'OWNER', :createdAt)
                        """)
                .param("workspaceId", id)
                .param("userId", ownerId)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    public List<WorkspaceView> findForUser(UUID userId, Instant now) {
        return jdbcClient.sql("""
                        SELECT w.id, w.name, w.type, m.role, w.created_at
                        FROM control.workspaces w
                        JOIN control.workspace_memberships m ON m.workspace_id = w.id
                        WHERE m.user_id = :userId
                          AND (w.expires_at IS NULL OR w.expires_at > :now)
                        ORDER BY w.created_at, w.id
                        """)
                .param("userId", userId)
                .param("now", Timestamp.from(now))
                .query(WorkspaceRepository::map)
                .list();
    }

    /** Empty when the workspace does not exist, has expired, or the user is not a member. */
    public Optional<WorkspaceView> findForUser(UUID workspaceId, UUID userId, Instant now) {
        return findForUser(userId, now).stream()
                .filter(workspace -> workspace.id().equals(workspaceId))
                .findFirst();
    }

    public void lock(UUID workspaceId) {
        jdbcClient.sql("SELECT id FROM control.workspaces WHERE id = :id FOR UPDATE")
                .param("id", workspaceId)
                .query(UUID.class)
                .single();
    }

    public void rename(UUID workspaceId, String name) {
        jdbcClient.sql("UPDATE control.workspaces SET name = :name WHERE id = :id")
                .param("name", name)
                .param("id", workspaceId)
                .update();
    }

    private static WorkspaceView map(ResultSet rs, int rowNum) throws SQLException {
        return new WorkspaceView(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("type"),
                Role.valueOf(rs.getString("role")),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    public record WorkspaceView(UUID id, String name, String type, Role role, Instant createdAt) {
    }
}

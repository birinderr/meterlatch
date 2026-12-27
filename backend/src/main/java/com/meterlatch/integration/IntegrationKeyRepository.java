package com.meterlatch.integration;

import com.meterlatch.common.Paging;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class IntegrationKeyRepository {

    private static final String SELECT = """
            SELECT id, label, key_prefix, can_admit, can_read, created_at, expires_at, revoked_at
            FROM control.integration_keys
            """;

    private final JdbcClient jdbcClient;

    public IntegrationKeyRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** Empty for a key that is unknown, revoked or expired, or whose guest workspace has ended. */
    public Optional<IntegrationPrincipal> findUsable(String keyHash, Instant now) {
        return jdbcClient.sql("""
                        SELECT k.id, k.project_id, k.can_admit, k.can_read, p.status
                        FROM control.integration_keys k
                        JOIN control.projects p ON p.id = k.project_id
                        JOIN control.workspaces w ON w.id = p.workspace_id
                        WHERE k.key_hash = :keyHash
                          AND k.revoked_at IS NULL
                          AND (k.expires_at IS NULL OR k.expires_at > :now)
                          AND (w.expires_at IS NULL OR w.expires_at > :now)
                        """)
                .param("keyHash", keyHash)
                .param("now", Timestamp.from(now))
                .query((rs, rowNum) -> new IntegrationPrincipal(
                        rs.getObject("id", UUID.class),
                        rs.getObject("project_id", UUID.class),
                        rs.getBoolean("can_admit"),
                        rs.getBoolean("can_read"),
                        "ACTIVE".equals(rs.getString("status"))
                ))
                .optional();
    }

    public int countUsable(UUID projectId, Instant now) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM control.integration_keys
                        WHERE project_id = :projectId
                          AND revoked_at IS NULL
                          AND (expires_at IS NULL OR expires_at > :now)
                        """)
                .param("projectId", projectId)
                .param("now", Timestamp.from(now))
                .query(Integer.class)
                .single();
    }

    public int count(UUID projectId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM control.integration_keys WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
    }

    public void insert(UUID id, UUID projectId, NewKey key, Instant createdAt) {
        jdbcClient.sql("""
                        INSERT INTO control.integration_keys (
                            id, project_id, label, key_prefix, key_hash, can_admit, can_read, created_at, expires_at
                        ) VALUES (
                            :id, :projectId, :label, :prefix, :hash, :canAdmit, :canRead, :createdAt, :expiresAt
                        )
                        """)
                .param("id", id)
                .param("projectId", projectId)
                .param("label", key.label())
                .param("prefix", key.prefix())
                .param("hash", key.hash())
                .param("canAdmit", key.canAdmit())
                .param("canRead", key.canRead())
                .param("createdAt", Timestamp.from(createdAt))
                .param("expiresAt", key.expiresAt() == null ? null : Timestamp.from(key.expiresAt()))
                .update();
    }

    /** Keys that are not revoked come first, so one that still works is never pushed off the first page. */
    public List<KeyView> list(UUID projectId, Instant now, Paging paging) {
        return jdbcClient.sql(SELECT + """
                        WHERE project_id = :projectId
                        ORDER BY (revoked_at IS NOT NULL), created_at DESC, id
                        LIMIT :size OFFSET :offset
                        """)
                .param("projectId", projectId)
                .param("size", paging.size())
                .param("offset", paging.offset())
                .query((rs, rowNum) -> map(rs, now))
                .list();
    }

    public Optional<KeyView> find(UUID projectId, UUID keyId, Instant now) {
        return jdbcClient.sql(SELECT + "WHERE project_id = :projectId AND id = :id")
                .param("projectId", projectId)
                .param("id", keyId)
                .query((rs, rowNum) -> map(rs, now))
                .optional();
    }

    public void revoke(UUID projectId, UUID keyId, Instant now) {
        jdbcClient.sql("""
                        UPDATE control.integration_keys SET revoked_at = :now
                        WHERE project_id = :projectId AND id = :id AND revoked_at IS NULL
                        """)
                .param("now", Timestamp.from(now))
                .param("projectId", projectId)
                .param("id", keyId)
                .update();
    }

    private static KeyView map(ResultSet rs, Instant now) throws SQLException {
        Instant expiresAt = instantOrNull(rs, "expires_at");
        List<KeyScope> scopes = new ArrayList<>();
        if (rs.getBoolean("can_admit")) {
            scopes.add(KeyScope.ADMIT);
        }
        if (rs.getBoolean("can_read")) {
            scopes.add(KeyScope.READ);
        }
        return new KeyView(
                rs.getObject("id", UUID.class),
                rs.getString("label"),
                rs.getString("key_prefix"),
                List.copyOf(scopes),
                status(instantOrNull(rs, "revoked_at"), expiresAt, now),
                rs.getTimestamp("created_at").toInstant(),
                expiresAt
        );
    }

    private static KeyStatus status(Instant revokedAt, Instant expiresAt, Instant now) {
        if (revokedAt != null) {
            return KeyStatus.REVOKED;
        }
        return expiresAt != null && !expiresAt.isAfter(now) ? KeyStatus.EXPIRED : KeyStatus.ACTIVE;
    }

    private static Instant instantOrNull(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public enum KeyScope { ADMIT, READ }

    public enum KeyStatus { ACTIVE, EXPIRED, REVOKED }

    public record NewKey(
            String label, String prefix, String hash, boolean canAdmit, boolean canRead, Instant expiresAt
    ) {
    }

    /** What may be shown again later. The key itself is never stored. */
    public record KeyView(
            UUID id,
            String label,
            String prefix,
            List<KeyScope> scopes,
            KeyStatus status,
            Instant createdAt,
            Instant expiresAt
    ) {
    }
}

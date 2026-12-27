package com.meterlatch.identity;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class SessionRepository {

    private final JdbcClient jdbcClient;

    public SessionRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public void insert(UUID id, UUID userId, String tokenHash, Instant createdAt, Instant expiresAt) {
        jdbcClient.sql("""
                        INSERT INTO control.sessions (id, user_id, token_hash, created_at, expires_at)
                        VALUES (:id, :userId, :tokenHash, :createdAt, :expiresAt)
                        """)
                .param("id", id)
                .param("userId", userId)
                .param("tokenHash", tokenHash)
                .param("createdAt", Timestamp.from(createdAt))
                .param("expiresAt", Timestamp.from(expiresAt))
                .update();
    }

    public Optional<OperatorPrincipal> findActive(String tokenHash, Instant now) {
        return jdbcClient.sql("""
                        SELECT s.id AS session_id, u.id AS user_id, u.email
                        FROM control.sessions s
                        JOIN control.users u ON u.id = s.user_id
                        WHERE s.token_hash = :tokenHash
                          AND s.revoked_at IS NULL
                          AND s.expires_at > :now
                          AND u.status = 'ACTIVE'
                        """)
                .param("tokenHash", tokenHash)
                .param("now", Timestamp.from(now))
                .query((rs, rowNum) -> new OperatorPrincipal(
                        rs.getObject("user_id", UUID.class),
                        rs.getString("email"),
                        rs.getObject("session_id", UUID.class)
                ))
                .optional();
    }

    public void revoke(UUID sessionId, Instant now) {
        jdbcClient.sql("UPDATE control.sessions SET revoked_at = :now WHERE id = :id AND revoked_at IS NULL")
                .param("now", Timestamp.from(now))
                .param("id", sessionId)
                .update();
    }

    public void deleteFinished(UUID userId, Instant now) {
        jdbcClient.sql("""
                        DELETE FROM control.sessions
                        WHERE user_id = :userId AND (expires_at <= :now OR revoked_at IS NOT NULL)
                        """)
                .param("userId", userId)
                .param("now", Timestamp.from(now))
                .update();
    }
}

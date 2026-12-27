package com.meterlatch.identity;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class UserRepository {

    private final JdbcClient jdbcClient;

    public UserRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** Returns false when the email is already registered. */
    public boolean insert(UUID id, String email, String passwordHash, Instant createdAt) {
        return jdbcClient.sql("""
                        INSERT INTO control.users (id, email, password_hash, status, created_at)
                        VALUES (:id, :email, :passwordHash, 'ACTIVE', :createdAt)
                        ON CONFLICT (email) DO NOTHING
                        """)
                .param("id", id)
                .param("email", email)
                .param("passwordHash", passwordHash)
                .param("createdAt", Timestamp.from(createdAt))
                .update() == 1;
    }

    public Optional<StoredUser> findByEmail(String email) {
        return jdbcClient.sql("""
                        SELECT id, email, password_hash, status
                        FROM control.users
                        WHERE email = :email
                        """)
                .param("email", email)
                .query((rs, rowNum) -> new StoredUser(
                        rs.getObject("id", UUID.class),
                        rs.getString("email"),
                        rs.getString("password_hash"),
                        "ACTIVE".equals(rs.getString("status"))
                ))
                .optional();
    }

    public record StoredUser(UUID id, String email, String passwordHash, boolean active) {
    }
}

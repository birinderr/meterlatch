package com.meterlatch.admission.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TenantRepository {

    private final JdbcClient jdbcClient;

    public TenantRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<TenantPrincipal> findByApiKeyHash(String apiKeyHash) {
        return jdbcClient.sql("""
                        SELECT id, name, active, demo_expires_at
                        FROM admission.tenants
                        WHERE api_key_hash = :hash
                        """)
                .param("hash", apiKeyHash)
                .query((rs, rowNum) -> new TenantPrincipal(
                        rs.getObject("id", UUID.class),
                        rs.getString("name"),
                        rs.getBoolean("active"),
                        toInstant(rs.getTimestamp("demo_expires_at"))
                ))
                .optional();
    }

    public void insert(UUID id, String name, String apiKeyHash, Instant createdAt) {
        jdbcClient.sql("""
                        INSERT INTO admission.tenants (id, name, api_key_hash, created_at, active)
                        VALUES (:id, :name, :hash, :createdAt, TRUE)
                        """)
                .param("id", id)
                .param("name", name)
                .param("hash", apiKeyHash)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    public void insertDemo(UUID id, String name, String tokenHash, Instant createdAt, Instant expiresAt) {
        jdbcClient.sql("""
                        INSERT INTO admission.tenants (id, name, api_key_hash, created_at, active, demo_expires_at)
                        VALUES (:id, :name, :hash, :createdAt, TRUE, :expiresAt)
                        """)
                .param("id", id)
                .param("name", name)
                .param("hash", tokenHash)
                .param("createdAt", Timestamp.from(createdAt))
                .param("expiresAt", Timestamp.from(expiresAt))
                .update();
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}

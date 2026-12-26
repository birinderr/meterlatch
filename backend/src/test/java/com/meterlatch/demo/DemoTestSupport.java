package com.meterlatch.demo;

import com.meterlatch.support.AdmitHttpClient.HttpResult;
import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

abstract class DemoTestSupport extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected JdbcClient jdbcClient;

    protected ApiHttpClient api;

    @BeforeEach
    void createClient() {
        api = new ApiHttpClient(objectMapper, port);
    }

    protected int port() {
        return port;
    }

    protected HttpResult requestSession(String scenario) {
        return api.postJson(null, "/api/v1/demo/sessions", "{\"scenario\":\"" + scenario + "\"}");
    }

    protected String newSession(String scenario) {
        HttpResult created = requestSession(scenario);
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return json(created).get("sessionToken").asString();
    }

    protected HttpResult requestRun(String token, String body) {
        return api.postJson(token, "/api/v1/demo/runs", body);
    }

    protected JsonNode run(String token, String body) {
        HttpResult result = requestRun(token, body);
        assertThat(result.status()).as(result.body()).isEqualTo(200);
        return json(result);
    }

    protected JsonNode get(String token, String path) {
        HttpResult result = api.get(token, path);
        assertThat(result.status()).as(result.body()).isEqualTo(200);
        return json(result);
    }

    protected JsonNode json(HttpResult result) {
        return objectMapper.readTree(result.body());
    }

    protected UUID tenantIdOf(String token) {
        return jdbcClient.sql("""
                        SELECT id FROM admission.tenants
                        WHERE api_key_hash = encode(sha256(convert_to(:token, 'UTF8')), 'hex')
                        """)
                .param("token", token)
                .query(UUID.class)
                .single();
    }

    protected void expireAt(UUID tenantId, Instant expiresAt) {
        jdbcClient.sql("UPDATE admission.tenants SET demo_expires_at = :at WHERE id = :id")
                .param("at", Timestamp.from(expiresAt))
                .param("id", tenantId)
                .update();
    }

    protected int rows(String table, UUID tenantId) {
        return jdbcClient.sql("SELECT COUNT(*) FROM " + table + " WHERE tenant_id = :id")
                .param("id", tenantId)
                .query(Integer.class)
                .single();
    }
}

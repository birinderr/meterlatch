package com.meterlatch.guest;

import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.Operator;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class GuestWorkspaceIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private GuestRepository guests;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void aGuestCanUseTheProductAndCannotSeeAnotherVisit() {
        JsonNode first = guest();
        JsonNode second = guest();
        String token = first.get("token").asString();
        String path = projectPath(first);
        ApiHttpClient http = new ApiHttpClient(mapper, port);

        var run = http.postJson(token, path + "/playground/runs", """
                {"kind":"RETRY","customerId":"sample-customer","meterKey":"document_analyses","units":1}
                """);
        assertThat(run.status()).as(run.body()).isEqualTo(200);
        JsonNode attempts = mapper.readTree(run.body()).get("attempts");
        assertThat(attempts).hasSize(2);
        assertThat(attempts.get(0).get("code").asString()).isEqualTo("ACCEPTED");
        assertThat(attempts.get(1).get("replayed").asBoolean()).isTrue();

        String meterId = mapper.readTree(http.get(token, path + "/meters").body()).get("items").get(0).get("id").asString();
        var usage = http.get(token, path + "/usage/summary?meterId=" + meterId);
        assertThat(usage.status()).as(usage.body()).isEqualTo(200);
        assertThat(mapper.readTree(usage.body()).get("usedUnits").asLong()).isEqualTo(1);

        assertThat(http.get(token, projectPath(second) + "/meters").status()).isEqualTo(404);

        Operator other = Operator.register(mapper, port);
        assertThat(other.get(path + "/meters").status()).isEqualTo(404);
    }

    @Test
    void guestCapsHoldEvenWhenTheRequestSkipsTheScreen() {
        JsonNode session = guest();
        ApiHttpClient http = new ApiHttpClient(mapper, port);
        String token = session.get("token").asString();
        String path = projectPath(session);

        assertThat(http.postJson(token, "/api/v2/workspaces", "{\"name\":\"Another\"}").status()).isEqualTo(409);
        for (int index = 2; index <= 5; index++) {
            var created = http.postJson(token, path + "/customers", "{\"externalId\":\"c" + index + "\"}");
            assertThat(created.status()).as(created.body()).isEqualTo(201);
        }
        assertThat(http.postJson(token, path + "/customers", "{\"externalId\":\"six\"}").status()).isEqualTo(409);
    }

    @Test
    void anExpiredVisitIsDeletedAndARealWorkspaceIsLeftAlone() {
        JsonNode session = guest();
        UUID workspace = UUID.fromString(session.get("workspaceId").asString());
        jdbc.sql("UPDATE control.workspaces SET expires_at = now() - interval '1 hour' WHERE id = :id")
                .param("id", workspace)
                .update();

        ApiHttpClient http = new ApiHttpClient(mapper, port);
        assertThat(http.get(session.get("token").asString(), "/api/v2/workspaces").body()).isEqualTo("[]");

        Operator owner = Operator.register(mapper, port);
        owner.createWorkspace();
        int realBefore = count("STANDARD");

        new GuestCleanup(
                new GuestProperties(true, 45, 40, 40, 200, 1, 3, 3, 3, 5, 2, 8, 10, 40, 2, 6, 20, 45, 0, 10),
                guests,
                transactionManager,
                Clock.systemUTC()
        ).deleteExpired();

        assertThat(jdbc.sql("SELECT COUNT(*) FROM control.workspaces WHERE id = :id")
                .param("id", workspace)
                .query(Integer.class)
                .single()).isZero();
        assertThat(count("STANDARD")).isEqualTo(realBefore);
    }

    private JsonNode guest() {
        var response = new ApiHttpClient(mapper, port).postJson(null, "/api/v2/guest/sessions", "");
        assertThat(response.status()).as(response.body()).isEqualTo(201);
        return mapper.readTree(response.body());
    }

    private static String projectPath(JsonNode session) {
        return "/api/v2/workspaces/" + session.get("workspaceId").asString()
                + "/projects/" + session.get("projectId").asString();
    }

    private int count(String type) {
        return jdbc.sql("SELECT COUNT(*) FROM control.workspaces WHERE type = :type")
                .param("type", type)
                .query(Integer.class)
                .single();
    }
}

package com.meterlatch.identity;

import com.meterlatch.support.AdmitHttpClient.HttpResult;
import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.Operator;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = "meterlatch.accounts.registration-enabled=false")
class RegistrationClosedIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Test
    void aClosedServerSaysSoAndCreatesNoAccount() {
        ApiHttpClient http = new ApiHttpClient(mapper, port);

        HttpResult config = http.get(null, "/api/v2/auth/config");
        HttpResult refused = http.postJson(
                null, "/api/v2/auth/register", Operator.credentials("new@example.com", Operator.PASSWORD));

        assertThat(mapper.readTree(config.body()).get("registrationEnabled").asBoolean()).isFalse();
        assertThat(refused.status()).isEqualTo(403);
        assertThat(mapper.readTree(refused.body()).get("code").asString()).isEqualTo("REGISTRATION_CLOSED");
    }
}

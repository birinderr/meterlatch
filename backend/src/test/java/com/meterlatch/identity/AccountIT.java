package com.meterlatch.identity;

import com.meterlatch.support.AdmitHttpClient.HttpResult;
import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.Operator;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AccountIT extends PostgresIntegrationTest {

    private static final String LOGIN = "/api/v2/auth/login";
    private static final String REGISTER = "/api/v2/auth/register";
    private static final String ME = "/api/v2/auth/me";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcClient jdbcClient;

    private ApiHttpClient http;

    @BeforeEach
    void setUp() {
        http = new ApiHttpClient(mapper, port);
    }

    @Test
    void registerSignsInAndLogoutEndsOnlyThatSession() {
        Operator first = Operator.register(mapper, port);
        Operator second = first.logInAgain();

        assertThat(first.ok(first.get(ME)).get("email").asString()).isEqualTo(first.email());
        assertThat(first.post("/api/v2/auth/logout", "").status()).isEqualTo(204);

        first.refused(first.get(ME), 401, "UNAUTHORIZED");
        assertThat(second.get(ME).status()).isEqualTo(200);
    }

    @Test
    void onlyHashesOfThePasswordAndSessionAreStored() {
        Operator operator = Operator.register(mapper, port);

        String passwordHash = jdbcClient.sql("SELECT password_hash FROM control.users WHERE email = :email")
                .param("email", operator.email()).query(String.class).single();
        String tokenHash = jdbcClient.sql("""
                        SELECT s.token_hash FROM control.sessions s
                        JOIN control.users u ON u.id = s.user_id WHERE u.email = :email
                        """)
                .param("email", operator.email()).query(String.class).single();

        assertThat(passwordHash).startsWith("$2").doesNotContain(Operator.PASSWORD);
        assertThat(tokenHash).doesNotContain(operator.token());
    }

    @Test
    void emailIsNotCaseSensitiveAndCannotBeRegisteredTwice() {
        Operator operator = Operator.register(mapper, port);
        String upper = operator.email().toUpperCase(Locale.ROOT);

        assertThat(http.postJson(null, LOGIN, Operator.credentials(upper, Operator.PASSWORD)).status()).isEqualTo(200);
        operator.refused(
                http.postJson(null, REGISTER, Operator.credentials(upper, Operator.PASSWORD)), 409, "ALREADY_EXISTS");
    }

    @Test
    void wrongPasswordAndUnknownEmailLookTheSame() {
        Operator operator = Operator.register(mapper, port);
        HttpResult wrong = http.postJson(null, LOGIN, Operator.credentials(operator.email(), "not the password"));
        HttpResult unknown = http.postJson(
                null, LOGIN, Operator.credentials("nobody-" + UUID.randomUUID() + "@example.com", "not the password"));

        operator.refused(wrong, 401, "INVALID_CREDENTIAL");
        operator.refused(unknown, 401, "INVALID_CREDENTIAL");
        assertThat(mapper.readTree(unknown.body()).get("message"))
                .isEqualTo(mapper.readTree(wrong.body()).get("message"));
    }

    @Test
    void repeatedAttemptsAreBlockedEvenWithTheRightPassword() {
        Operator operator = Operator.register(mapper, port);
        for (int attempt = 0; attempt < 10; attempt++) {
            http.postJson(null, LOGIN, Operator.credentials(operator.email(), "guess number " + attempt));
        }

        HttpResult blocked = http.postJson(null, LOGIN, Operator.credentials(operator.email(), Operator.PASSWORD));

        operator.refused(blocked, 429, "RATE_LIMITED");
        assertThat(blocked.retryAfterHeader()).isNotNull();
        assertThat(operator.get(ME).status()).as("an existing session keeps working").isEqualTo(200);
    }

    @Test
    void unusableRegistrationsAreRefusedWithoutEchoingThePassword() {
        String email = "short-" + UUID.randomUUID() + "@example.com";
        HttpResult shortPassword = http.postJson(null, REGISTER, Operator.credentials(email, "tiny-pw"));
        HttpResult longPassword = http.postJson(null, REGISTER, Operator.credentials(email, "x".repeat(73)));
        HttpResult badEmail = http.postJson(null, REGISTER, Operator.credentials("not-an-email", Operator.PASSWORD));

        assertThat(shortPassword.status()).isEqualTo(400);
        assertThat(shortPassword.body()).doesNotContain("tiny-pw");
        assertThat(longPassword.status()).isEqualTo(400);
        assertThat(badEmail.status()).isEqualTo(400);
    }

    @Test
    void aSessionCookieSurvivesWithoutTheAuthorizationHeader() throws Exception {
        var cookies = new java.net.CookieManager(null, java.net.CookiePolicy.ACCEPT_ALL);
        var client = java.net.http.HttpClient.newBuilder().cookieHandler(cookies).build();
        client.send(
                java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create("http://localhost:" + port + "/api/v2/auth/config"))
                        .GET()
                        .build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        String csrf = cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> "XSRF-TOKEN".equals(cookie.getName()))
                .map(java.net.HttpCookie::getValue)
                .findFirst()
                .orElseThrow();
        String email = "cookie-" + UUID.randomUUID() + "@example.com";
        var registered = client.send(
                java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create("http://localhost:" + port + REGISTER))
                        .header("Content-Type", "application/json")
                        .header("X-XSRF-TOKEN", csrf)
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                                Operator.credentials(email, Operator.PASSWORD)))
                        .build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());

        assertThat(registered.statusCode()).isEqualTo(201);
        assertThat(registered.headers().allValues("Set-Cookie").toString()).contains("ml_session=");
        assertThat(registered.headers().allValues("Set-Cookie").toString()).contains("HttpOnly");

        var me = client.send(
                java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create("http://localhost:" + port + ME))
                        .GET()
                        .build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(me.body()).get("email").asString()).isEqualTo(email);
        assertThat(mapper.readTree(me.body()).get("guest").asBoolean()).isFalse();
        assertThat(cookies.getCookieStore().getCookies().stream().map(java.net.HttpCookie::getName))
                .contains("XSRF-TOKEN");

        var refused = client.send(
                java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create("http://localhost:" + port + "/api/v2/workspaces"))
                        .header("Content-Type", "application/json")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"name\":\"Acme\"}"))
                        .build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(refused.statusCode()).isEqualTo(403);

        String csrfAfterMe = cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> "XSRF-TOKEN".equals(cookie.getName()))
                .map(java.net.HttpCookie::getValue)
                .findFirst()
                .orElseThrow();
        var created = client.send(
                java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create("http://localhost:" + port + "/api/v2/workspaces"))
                        .header("Content-Type", "application/json")
                        .header("X-XSRF-TOKEN", csrfAfterMe)
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"name\":\"Acme\"}"))
                        .build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).isEqualTo(201);
    }

    @Test
    void aDisabledAccountLosesItsOpenSessions() {
        Operator operator = Operator.register(mapper, port);
        jdbcClient.sql("UPDATE control.users SET status = 'DISABLED' WHERE email = :email")
                .param("email", operator.email()).update();

        operator.refused(operator.get(ME), 401, "UNAUTHORIZED");
        operator.refused(
                http.postJson(null, LOGIN, Operator.credentials(operator.email(), Operator.PASSWORD)),
                401, "INVALID_CREDENTIAL");
    }
}

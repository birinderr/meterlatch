package com.meterlatch.client;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class MeterLatchClientTest {

    private static final String KEY = "test-project-key";
    private static final String RECEIPT = """
            {"decision":"ACCEPTED","decisionId":"d-1","eventId":"e-1","customerId":"customer-1","meterKey":"calls",
             "units":1,"quotaLimit":3,"usedUnits":1,"remainingUnits":2,"periodStart":"2026-12-01T00:00:00Z",
             "periodEnd":"2027-01-01T00:00:00Z","somethingNew":true}""";

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final List<Reply> replies = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::answer);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsTheRequestAndReadsTheReceipt() {
        replies.add(new Reply(200, RECEIPT));

        AdmitResult result = client().admit("customer-1", "calls", 1, "operation-1");

        assertThat(result).isEqualTo(new AdmitResult.Accepted(
                "d-1", 3, 1, 2, Instant.parse("2027-01-01T00:00:00Z"), false));
        Received request = received.getFirst();
        assertThat(request.path()).isEqualTo("/api/v2/usage/admit");
        assertThat(request.authorization()).isEqualTo("Bearer " + KEY);
        assertThat(request.body()).contains("\"customerId\":\"customer-1\"", "\"meterKey\":\"calls\"", "\"units\":1");
    }

    @Test
    void retriesALostAnswerWithTheSameOperationId() {
        replies.add(new Reply(0, ""));
        replies.add(new Reply(503, "{\"code\":\"DEPENDENCY_UNAVAILABLE\"}"));
        replies.add(new Reply(200, RECEIPT));

        assertThat(client().admit("customer-1", "calls", 1, "operation-1")).isInstanceOf(AdmitResult.Accepted.class);
        assertThat(received).hasSize(3).extracting(Received::operationId).containsOnly("operation-1");
    }

    @Test
    void givesUpAfterTheLastAttempt() {
        replies.add(new Reply(503, "{}"));

        assertThatThrownBy(() -> client().admit("customer-1", "calls", 1, "operation-1"))
                .isInstanceOf(MeterLatchUnavailableException.class)
                .hasMessageContaining("3 attempts");
        assertThat(received).hasSize(3);
    }

    @Test
    void aSlowServerCountsAsNoAnswer() {
        replies.add(new Reply(-1, ""));
        MeterLatchClient impatient = MeterLatchClient.builder(baseUrl(), KEY)
                .timeout(Duration.ofMillis(100)).maxAttempts(1).build();

        assertThatThrownBy(() -> impatient.admit("customer-1", "calls", 1, "operation-1"))
                .isInstanceOf(MeterLatchUnavailableException.class);
    }

    @Test
    void refusalsAreResultsAndAreNotRetried() {
        replies.add(new Reply(429, "{\"code\":\"QUOTA_EXCEEDED\",\"resetAt\":\"2027-01-01T00:00:00Z\"}"));
        replies.add(new Reply(429, "{\"code\":\"RATE_LIMITED\",\"retryAfterSeconds\":7}"));

        assertThat(client().admit("customer-1", "calls", 1, "operation-1"))
                .isEqualTo(new AdmitResult.QuotaExceeded(Instant.parse("2027-01-01T00:00:00Z")));
        assertThat(client().admit("customer-1", "calls", 1, "operation-2"))
                .isEqualTo(new AdmitResult.RateLimited(Duration.ofSeconds(7)));
        assertThat(received).hasSize(2);
    }

    @Test
    void setupMistakesAreThrownWithTheServersCode() {
        replies.add(new Reply(403, "{\"code\":\"NO_ACTIVE_PLAN\",\"message\":\"This customer has no plan\"}"));

        MeterLatchRequestException failure = catchThrowableOfType(
                MeterLatchRequestException.class, () -> client().admit("customer-1", "calls", 1, "operation-1"));

        assertThat(failure.code()).isEqualTo("NO_ACTIVE_PLAN");
        assertThat(failure.status()).isEqualTo(403);
        assertThat(received).hasSize(1);
    }

    @Test
    void anUnreadableAnswerIsNeverTreatedAsAccepted() {
        replies.add(new Reply(200, "<html>proxy page</html>"));
        replies.add(new Reply(200, "{}"));

        for (String operation : List.of("operation-1", "operation-2")) {
            assertThatThrownBy(() -> client().admit("customer-1", "calls", 1, operation))
                    .isInstanceOf(MeterLatchUnavailableException.class);
        }
    }

    @Test
    void theKeyIsNotPrintedAndNotSentInTheClear() {
        assertThat(client().toString()).doesNotContain(KEY);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MeterLatchClient.builder("http://meter.example.com", KEY).build())
                .withMessageNotContaining(KEY);
        assertThatIllegalArgumentException().isThrownBy(() -> MeterLatchClient.builder("ftp://localhost", KEY).build());
        assertThatIllegalArgumentException().isThrownBy(() -> MeterLatchClient.builder(baseUrl(), " "));
        MeterLatchClient.builder("https://meter.example.com", KEY).build();
        MeterLatchClient.builder("http://meter.internal", KEY).allowPlainHttp().build();
    }

    private MeterLatchClient client() {
        return MeterLatchClient.builder(baseUrl(), KEY).build();
    }

    private String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort() + "/";
    }

    /** Uses each reply once, then repeats the last one. */
    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            received.add(new Received(
                    exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
            ));
            Reply reply = replies.size() > 1 ? replies.removeFirst() : replies.getFirst();
            if (reply.status() == -1) {
                Thread.sleep(500);
            }
            if (reply.status() > 0) {
                byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply.status(), body.length);
                exchange.getResponseBody().write(body);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private record Received(String path, String authorization, String operationId, String body) {
    }

    /** Status 0 drops the connection without an answer; -1 answers too late. */
    private record Reply(int status, String body) {
    }
}

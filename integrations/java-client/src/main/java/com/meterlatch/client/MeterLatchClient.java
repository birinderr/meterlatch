package com.meterlatch.client;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Asks MeterLatch whether a customer may use a meter. Create one and share it; it is thread-safe.
 * Use it only on a server: the project key must never reach a browser or a mobile app.
 */
public final class MeterLatchClient {

    private static final Set<Integer> RETRYABLE = Set.of(502, 503, 504);
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final Duration FIRST_PAUSE = Duration.ofMillis(100);

    private final URI admitUri;
    private final String projectKey;
    private final Duration timeout;
    private final int maxAttempts;
    private final HttpClient http;
    private final JsonMapper mapper = JsonMapper.builder().build();

    private MeterLatchClient(Builder builder) {
        this.admitUri = URI.create(builder.baseUrl.toString().replaceAll("/+$", "") + "/api/v2/usage/admit");
        this.projectKey = builder.projectKey;
        this.timeout = builder.timeout;
        this.maxAttempts = builder.maxAttempts;
        // Redirects stay off, so the key is never sent to another host.
        this.http = HttpClient.newBuilder()
                .connectTimeout(builder.timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public static Builder builder(String baseUrl, String projectKey) {
        return new Builder(baseUrl, projectKey);
    }

    /**
     * Counts the units if the customer's plan allows them.
     *
     * @param customerId  your own ID for the customer
     * @param operationId names this piece of work, 8 to 128 visible characters; reuse it when repeating
     *                    the same work, and never for different work
     * @throws MeterLatchRequestException     when the request can never succeed as it is
     * @throws MeterLatchUnavailableException when no answer arrived after the retries
     */
    public AdmitResult admit(String customerId, String meterKey, int units, String operationId) {
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(meterKey, "meterKey");
        Objects.requireNonNull(operationId, "operationId");
        HttpRequest request = HttpRequest.newBuilder(admitUri)
                .timeout(timeout)
                .header("Authorization", "Bearer " + projectKey)
                .header("Idempotency-Key", operationId)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(
                        Map.of("customerId", customerId, "meterKey", meterKey, "units", units))))
                .build();
        return read(send(request));
    }

    /** Every attempt carries the same operation ID, so a lost answer cannot be counted twice. */
    private HttpResponse<String> send(HttpRequest request) {
        IOException lastFailure = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (!RETRYABLE.contains(response.statusCode())) {
                    return response;
                }
                lastFailure = new IOException("MeterLatch answered " + response.statusCode());
                if (attempt < maxAttempts) {
                    pause(attempt);
                }
            } catch (IOException ex) {
                lastFailure = ex;
                if (attempt < maxAttempts) {
                    pause(attempt);
                }
            } catch (InterruptedException ex) {
                throw interrupted(ex);
            }
        }
        throw new MeterLatchUnavailableException("MeterLatch did not answer after " + maxAttempts + " attempts", lastFailure);
    }

    private static void pause(int attempt) {
        try {
            Thread.sleep(FIRST_PAUSE.multipliedBy(1L << (attempt - 1)));
        } catch (InterruptedException ex) {
            throw interrupted(ex);
        }
    }

    private static MeterLatchUnavailableException interrupted(InterruptedException ex) {
        Thread.currentThread().interrupt();
        return new MeterLatchUnavailableException("Interrupted while waiting for MeterLatch", ex);
    }

    private AdmitResult read(HttpResponse<String> response) {
        try {
            JsonNode body = mapper.readTree(response.body());
            if (response.statusCode() == 200) {
                return new AdmitResult.Accepted(
                        body.required("decisionId").asString(),
                        body.required("quotaLimit").asLong(),
                        body.required("usedUnits").asLong(),
                        body.required("remainingUnits").asLong(),
                        Instant.parse(body.required("periodEnd").asString()),
                        response.headers().firstValue("Idempotency-Replayed").map(Boolean::parseBoolean).orElse(false)
                );
            }
            String code = body.path("code").asString("UNKNOWN");
            return switch (code) {
                case "QUOTA_EXCEEDED" -> new AdmitResult.QuotaExceeded(Instant.parse(body.required("resetAt").asString()));
                case "RATE_LIMITED" -> new AdmitResult.RateLimited(
                        Duration.ofSeconds(Math.max(1, body.path("retryAfterSeconds").asLong(1))));
                default -> throw new MeterLatchRequestException(
                        response.statusCode(), code, body.path("message").asString("MeterLatch refused the request"));
            };
        } catch (JacksonException | DateTimeException ex) {
            throw new MeterLatchUnavailableException(
                    "MeterLatch sent an answer that could not be read (" + response.statusCode() + ")", ex);
        }
    }

    /** Leaves out the key, so the client can be logged. */
    @Override
    public String toString() {
        return "MeterLatchClient[" + admitUri + "]";
    }

    public static final class Builder {

        private final URI baseUrl;
        private final String projectKey;
        private Duration timeout = Duration.ofSeconds(3);
        private int maxAttempts = 3;
        private boolean plainHttpAllowed;

        private Builder(String baseUrl, String projectKey) {
            this.baseUrl = URI.create(Objects.requireNonNull(baseUrl, "baseUrl"));
            if (projectKey == null || projectKey.isBlank()) {
                throw new IllegalArgumentException("The project key is missing");
            }
            this.projectKey = projectKey.trim();
        }

        /** How long one attempt may take. The default is 3 seconds. */
        public Builder timeout(Duration value) {
            if (value.isNegative() || value.isZero()) {
                throw new IllegalArgumentException("The timeout must be positive");
            }
            this.timeout = value;
            return this;
        }

        /** Attempts in total, from 1 to 5. The default is 3. */
        public Builder maxAttempts(int value) {
            if (value < 1 || value > 5) {
                throw new IllegalArgumentException("maxAttempts must be from 1 to 5");
            }
            this.maxAttempts = value;
            return this;
        }

        /** Sends the key unencrypted to hosts other than this computer. Only for a trusted private network. */
        public Builder allowPlainHttp() {
            this.plainHttpAllowed = true;
            return this;
        }

        public MeterLatchClient build() {
            boolean secure = "https".equalsIgnoreCase(baseUrl.getScheme());
            boolean plain = "http".equalsIgnoreCase(baseUrl.getScheme());
            if (baseUrl.getHost() == null || !(secure || plain)) {
                throw new IllegalArgumentException("The base URL must start with https:// or http://");
            }
            if (plain && !plainHttpAllowed && !LOCAL_HOSTS.contains(baseUrl.getHost())) {
                throw new IllegalArgumentException("Use https:// so the project key is not sent in the clear");
            }
            return new MeterLatchClient(this);
        }
    }
}

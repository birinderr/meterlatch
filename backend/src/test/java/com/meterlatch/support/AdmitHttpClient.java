package com.meterlatch.support;

import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

public final class AdmitHttpClient {

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final ObjectMapper objectMapper;
    private final int port;

    public AdmitHttpClient(ObjectMapper objectMapper, int port) {
        this.objectMapper = objectMapper;
        this.port = port;
    }

    public HttpResult admit(String apiKey, String idempotencyKey, String feature, Integer units) {
        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "feature", feature,
                    "units", units
            ));
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + "/api/v1/usage/admit"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            if (apiKey != null) {
                builder.header("Authorization", "Bearer " + apiKey);
            }
            if (idempotencyKey != null) {
                builder.header("Idempotency-Key", idempotencyKey);
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            return new HttpResult(
                    response.statusCode(),
                    response.body(),
                    response.headers().firstValue("Idempotency-Replayed").orElse(null),
                    response.headers().firstValue("Retry-After").orElse(null)
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Admission HTTP call failed", ex);
        }
    }

    public record HttpResult(int status, String body, String replayedHeader, String retryAfterHeader) {
        public <T> T as(ObjectMapper mapper, Class<T> type) {
            return mapper.readValue(body, type);
        }
    }
}

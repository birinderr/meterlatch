package com.meterlatch.support;

import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public final class ApiHttpClient {

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final ObjectMapper objectMapper;
    private final int port;

    public ApiHttpClient(ObjectMapper objectMapper, int port) {
        this.objectMapper = objectMapper;
        this.port = port;
    }

    public AdmitHttpClient.HttpResult get(String apiKey, String path) {
        return send("GET", apiKey, path, null);
    }

    public AdmitHttpClient.HttpResult post(String apiKey, String path) {
        return send("POST", apiKey, path, "");
    }

    public AdmitHttpClient.HttpResult postJson(String apiKey, String path, String json) {
        return send("POST", apiKey, path, json);
    }

    public AdmitHttpClient.HttpResult putJson(String token, String path, String json) {
        return send("PUT", token, path, json);
    }

    public AdmitHttpClient.HttpResult patchJson(String token, String path, String json) {
        return send("PATCH", token, path, json);
    }

    private AdmitHttpClient.HttpResult send(String method, String apiKey, String path, String body) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(30));
            if (body != null && !body.isEmpty()) {
                builder.header("Content-Type", "application/json");
            }
            if (apiKey != null) {
                builder.header("Authorization", "Bearer " + apiKey);
            }
            if ("GET".equals(method)) {
                builder.GET();
            } else {
                builder.method(method, HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            return new AdmitHttpClient.HttpResult(
                    response.statusCode(),
                    response.body(),
                    response.headers().firstValue("Idempotency-Replayed").orElse(null),
                    response.headers().firstValue("Retry-After").orElse(null)
            );
        } catch (Exception ex) {
            throw new IllegalStateException("API call failed: " + method + " " + path, ex);
        }
    }

    public <T> T read(AdmitHttpClient.HttpResult result, Class<T> type) {
        return objectMapper.readValue(result.body(), type);
    }
}

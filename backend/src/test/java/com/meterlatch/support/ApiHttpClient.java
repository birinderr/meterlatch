package com.meterlatch.support;

import tools.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public final class ApiHttpClient {

    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .cookieHandler(cookies)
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
            } else if (!"GET".equals(method)) {
                builder.header("X-XSRF-TOKEN", csrfToken());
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

    private String csrfToken() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v2/auth/config"))
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
        httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        return cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> "XSRF-TOKEN".equals(cookie.getName()))
                .map(HttpCookie::getValue)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("The CSRF cookie was not set"));
    }

    public <T> T read(AdmitHttpClient.HttpResult result, Class<T> type) {
        return objectMapper.readValue(result.body(), type);
    }
}

package com.meterlatch.support;

import com.meterlatch.support.AdmitHttpClient.HttpResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A developer's backend calling the usage API over real HTTP with its project key. */
public final class DeveloperApp {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final int port;
    private final String key;

    public DeveloperApp(ObjectMapper mapper, int port, String key) {
        this.mapper = mapper;
        this.port = port;
        this.key = key;
    }

    public HttpResult admit(String customerId, String meterKey, int units) {
        return admit(customerId, meterKey, units, UUID.randomUUID().toString());
    }

    public HttpResult admit(String customerId, String meterKey, int units, String operationId) {
        String body = "{\"customerId\":\"" + customerId + "\",\"meterKey\":\"" + meterKey + "\",\"units\":" + units + "}";
        return admitRaw(body, operationId);
    }

    public HttpResult admitRaw(String body, String operationId) {
        HttpRequest.Builder request = request("/admit")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (operationId != null) {
            request.header("Idempotency-Key", operationId);
        }
        return send(request.build());
    }

    public HttpResult allowance(String customerId, String meterKey) {
        return send(request("/customers/" + customerId + "/meters/" + meterKey).GET().build());
    }

    public JsonNode ok(HttpResult result) {
        assertThat(result.status()).as(result.body()).isEqualTo(200);
        return mapper.readTree(result.body());
    }

    public void refused(HttpResult result, int status, String code) {
        assertThat(result.status()).as(result.body()).isEqualTo(status);
        assertThat(mapper.readTree(result.body()).get("code").asString()).isEqualTo(code);
    }

    private HttpRequest.Builder request(String path) {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v2/usage" + path))
                .timeout(Duration.ofSeconds(30));
        return key == null ? request : request.header("Authorization", "Bearer " + key);
    }

    private HttpResult send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return new HttpResult(
                    response.statusCode(),
                    response.body(),
                    response.headers().firstValue("Idempotency-Replayed").orElse(null),
                    response.headers().firstValue("Retry-After").orElse(null)
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Usage API call failed", ex);
        }
    }
}

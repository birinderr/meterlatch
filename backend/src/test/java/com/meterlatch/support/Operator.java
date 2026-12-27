package com.meterlatch.support;

import com.meterlatch.support.AdmitHttpClient.HttpResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A signed-in person using the control API over real HTTP. */
public final class Operator {

    public static final String PASSWORD = "correct horse battery";

    private final ApiHttpClient http;
    private final ObjectMapper mapper;
    private final String email;
    private final String token;

    private Operator(ApiHttpClient http, ObjectMapper mapper, String email, String token) {
        this.http = http;
        this.mapper = mapper;
        this.email = email;
        this.token = token;
    }

    public static Operator register(ObjectMapper mapper, int port) {
        ApiHttpClient http = new ApiHttpClient(mapper, port);
        String email = "user-" + UUID.randomUUID() + "@example.com";
        HttpResult result = http.postJson(null, "/api/v2/auth/register", credentials(email, PASSWORD));
        assertThat(result.status()).as(result.body()).isEqualTo(201);
        return new Operator(http, mapper, email, mapper.readTree(result.body()).get("token").asString());
    }

    /** A new session for the same person, for tests that move the clock past the old one. */
    public Operator logInAgain() {
        HttpResult result = http.postJson(null, "/api/v2/auth/login", credentials(email, PASSWORD));
        assertThat(result.status()).as(result.body()).isEqualTo(200);
        return new Operator(http, mapper, email, mapper.readTree(result.body()).get("token").asString());
    }

    public static String credentials(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    public String email() {
        return email;
    }

    public String token() {
        return token;
    }

    public HttpResult get(String path) {
        return http.get(token, path);
    }

    public HttpResult post(String path, String json) {
        return http.postJson(token, path, json);
    }

    public HttpResult put(String path, String json) {
        return http.putJson(token, path, json);
    }

    public HttpResult patch(String path, String json) {
        return http.patchJson(token, path, json);
    }

    public JsonNode ok(HttpResult result) {
        assertThat(result.status()).as(result.body()).isBetween(200, 201);
        return mapper.readTree(result.body());
    }

    public void refused(HttpResult result, int status, String code) {
        assertThat(result.status()).as(result.body()).isEqualTo(status);
        assertThat(mapper.readTree(result.body()).get("code").asString()).isEqualTo(code);
    }

    public String createWorkspace() {
        return "/api/v2/workspaces/" + id(ok(post("/api/v2/workspaces", "{\"name\":\"Acme\"}")));
    }

    /** Creates a workspace and project, and returns the project's base path. */
    public String createProject() {
        return createProject(createWorkspace(), "docs-api");
    }

    public String createProject(String workspace, String slug) {
        String json = "{\"slug\":\"" + slug + "\",\"name\":\"Docs API\"}";
        return workspace + "/projects/" + id(ok(post(workspace + "/projects", json)));
    }

    public String createMeter(String project, String key) {
        String json = "{\"key\":\"" + key + "\",\"displayName\":\"Meter\",\"unitLabel\":\"units\"}";
        return id(ok(post(project + "/meters", json)));
    }

    /** Creates a plan with an empty draft and returns its path. */
    public String createPlan(String project, String key) {
        JsonNode created = ok(post(project + "/plans", "{\"key\":\"" + key + "\",\"name\":\"" + key + "\"}"));
        return project + "/plans/" + id(created.get("plan"));
    }

    public String createCustomer(String project, String externalId) {
        return project + "/customers/" + id(ok(post(project + "/customers", customer(externalId))));
    }

    /** Creates a published plan with one meter and returns the version's ID. */
    public String publishedVersion(String project, String planKey, String meterKey, long quota) {
        return publishedVersion(project, planKey, limit(meterKey, quota));
    }

    public String publishedVersion(String project, String planKey, String limit) {
        String plan = createPlan(project, planKey);
        ok(put(plan + "/versions/1/limits", limits(limit)));
        return id(ok(post(plan + "/versions/1/publish", "")).get("versions").get(0));
    }

    /** Returns the new key's secret and its path. */
    public ProjectKey createKey(String project, String scopes) {
        JsonNode created = ok(post(project + "/keys", "{\"label\":\"Backend\",\"scopes\":[" + scopes + "]}"));
        return new ProjectKey(created.get("secret").asString(), project + "/keys/" + id(created.get("key")));
    }

    public record ProjectKey(String secret, String path) {
    }

    public static String customer(String externalId) {
        return "{\"externalId\":\"" + externalId + "\"}";
    }

    public static String limits(String... limits) {
        return "{\"limits\":[" + String.join(",", limits) + "]}";
    }

    public static String limit(String meterKey, long quota) {
        return limit(meterKey, quota, 10);
    }

    public static String limit(String meterKey, long quota, int requestsPerMinute) {
        return "{\"meterKey\":\"" + meterKey + "\",\"monthlyQuota\":" + quota
                + ",\"rateLimitRequests\":" + requestsPerMinute + ",\"rateWindowSeconds\":60}";
    }

    public static String assignment(String versionId, String effective) {
        return "{\"planVersionId\":\"" + versionId + "\",\"effective\":\"" + effective + "\"}";
    }

    public static String id(JsonNode node) {
        return node.get("id").asString();
    }
}

package com.meterlatch.catalog;

import com.meterlatch.support.AdmitHttpClient.HttpResult;
import com.meterlatch.support.Operator;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.meterlatch.support.Operator.assignment;
import static com.meterlatch.support.Operator.limit;
import static com.meterlatch.support.Operator.limits;
import static org.assertj.core.api.Assertions.assertThat;

class PlanVersionIT extends PostgresIntegrationTest {

    private static final int THREADS = 8;

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    private Operator owner;
    private String project;

    @BeforeEach
    void setUp() {
        owner = Operator.register(mapper, port);
        project = owner.createProject();
        owner.createMeter(project, "api_calls");
        owner.createMeter(project, "pages");
    }

    @Test
    void aPublishedVersionCannotBeEditedOrPublishedAgain() {
        String plan = owner.createPlan(project, "free");
        owner.ok(owner.put(plan + "/versions/1/limits", limits(limit("api_calls", 100), limit("pages", 500))));
        owner.ok(owner.post(plan + "/versions/1/publish", ""));

        owner.refused(owner.put(plan + "/versions/1/limits", limits(limit("api_calls", 1))), 409, "VERSION_PUBLISHED");
        owner.refused(owner.post(plan + "/versions/1/publish", ""), 409, "VERSION_PUBLISHED");

        JsonNode version = version(plan, 1);
        assertThat(version.get("limits")).hasSize(2);
        assertThat(version.get("limits").get(0).get("monthlyQuota").asLong()).isEqualTo(100);
    }

    @Test
    void aNewVersionStartsFromACopyAndLeavesTheOldOneAlone() {
        String plan = owner.createPlan(project, "free");
        owner.ok(owner.put(plan + "/versions/1/limits", limits(limit("api_calls", 100))));
        owner.ok(owner.post(plan + "/versions/1/publish", ""));

        owner.ok(owner.post(plan + "/versions", "{\"cloneFromVersion\":1}"));
        assertThat(quota(plan, 2)).isEqualTo(100);
        owner.ok(owner.put(plan + "/versions/2/limits", limits(limit("api_calls", 250))));
        owner.ok(owner.post(plan + "/versions/2/publish", ""));

        assertThat(quota(plan, 1)).isEqualTo(100);
        assertThat(quota(plan, 2)).isEqualTo(250);
        assertThat(owner.ok(owner.get(plan)).get("plan").get("publishedVersionId").asString())
                .isEqualTo(Operator.id(version(plan, 2)));
    }

    @Test
    void aPlanHasAtMostOneDraft() {
        String plan = owner.createPlan(project, "free");

        owner.refused(owner.post(plan + "/versions", "{}"), 409, "DRAFT_EXISTS");
    }

    @Test
    void anEmptyDraftCannotBePublished() {
        String plan = owner.createPlan(project, "free");

        owner.refused(owner.post(plan + "/versions/1/publish", ""), 409, "PLAN_HAS_NO_LIMITS");
    }

    @Test
    void badLimitsAreRefusedAndTheDraftKeepsItsOldOnes() {
        String plan = owner.createPlan(project, "free");
        String path = plan + "/versions/1/limits";
        owner.ok(owner.put(path, limits(limit("api_calls", 100))));

        owner.refused(owner.put(path, limits(limit("pages", 5), limit("pages", 6))), 400, "INVALID_REQUEST");
        owner.refused(owner.put(path, limits(limit("pages", 5), limit("unknown", 6))), 400, "INVALID_REQUEST");
        owner.refused(owner.put(path, limits(limit("pages", 0))), 400, "INVALID_REQUEST");
        owner.refused(owner.put(path, limits(limit("pages", 1_000_000_001L))), 400, "INVALID_REQUEST");

        assertThat(quota(plan, 1)).isEqualTo(100);
    }

    @Test
    void aMeterInUseCannotBeArchivedAndAnArchivedOneCannotBePublished() {
        String meters = project + "/meters/";
        String apiCalls = meterId("api_calls");
        String versionId = owner.publishedVersion(project, "free", "api_calls", 100);
        String customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(versionId, "NEXT")));

        owner.refused(owner.patch(meters + apiCalls, "{\"archived\":true}"), 409, "METER_IN_USE");

        String plan = owner.createPlan(project, "pro");
        owner.ok(owner.put(plan + "/versions/1/limits", limits(limit("pages", 5))));
        owner.ok(owner.patch(meters + meterId("pages"), "{\"archived\":true}"));
        owner.refused(owner.post(plan + "/versions/1/publish", ""), 409, "METER_ARCHIVED");
        owner.refused(owner.put(plan + "/versions/1/limits", limits(limit("pages", 9))), 409, "METER_ARCHIVED");
    }

    @Test
    void keysAreUniqueInsideAProjectOnly() {
        String meterJson = "{\"key\":\"pages\",\"displayName\":\"Again\",\"unitLabel\":\"pages\"}";
        owner.refused(owner.post(project + "/meters", meterJson), 409, "ALREADY_EXISTS");

        owner.ok(owner.post(owner.createProject() + "/meters", meterJson));
        owner.refused(
                owner.post(project + "/meters", "{\"key\":\"Bad Key\",\"displayName\":\"x\",\"unitLabel\":\"x\"}"),
                400, "INVALID_REQUEST");
    }

    @Test
    void editsRacingWithPublishNeverChangeAPublishedVersion() throws Exception {
        String plan = owner.createPlan(project, "free");
        String limitsPath = plan + "/versions/1/limits";
        owner.ok(owner.put(limitsPath, limits(limit("api_calls", 1))));

        List<Callable<HttpResult>> calls = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            long quota = 100L + i;
            calls.add(i == THREADS / 2
                    ? () -> owner.post(plan + "/versions/1/publish", "")
                    : () -> owner.put(limitsPath, limits(limit("api_calls", quota))));
        }
        List<HttpResult> results = runTogether(calls);

        JsonNode atPublish = owner.ok(results.get(THREADS / 2)).get("versions").get(0).get("limits");
        assertThat(version(plan, 1).get("limits")).isEqualTo(atPublish);
        assertThat(results).allSatisfy(result -> assertThat(result.status()).isIn(200, 409));
    }

    @Test
    void draftsCreatedTogetherLeaveExactlyOne() throws Exception {
        String plan = owner.createPlan(project, "free");
        owner.ok(owner.put(plan + "/versions/1/limits", limits(limit("api_calls", 1))));
        owner.ok(owner.post(plan + "/versions/1/publish", ""));

        List<Callable<HttpResult>> calls = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            calls.add(() -> owner.post(plan + "/versions", "{}"));
        }
        List<HttpResult> results = runTogether(calls);

        assertThat(results).filteredOn(result -> result.status() == 201).hasSize(1);
        assertThat(results).filteredOn(result -> result.status() == 409).hasSize(THREADS - 1);
        assertThat(owner.ok(owner.get(plan)).get("versions")).hasSize(2);
    }

    private static List<HttpResult> runTogether(List<Callable<HttpResult>> calls) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(calls.size())) {
            List<HttpResult> results = new ArrayList<>();
            for (Future<HttpResult> future : pool.invokeAll(calls)) {
                results.add(future.get());
            }
            return results;
        }
    }

    private String meterId(String key) {
        for (JsonNode meter : owner.ok(owner.get(project + "/meters")).get("items")) {
            if (key.equals(meter.get("key").asString())) {
                return Operator.id(meter);
            }
        }
        throw new IllegalStateException("No meter " + key);
    }

    private long quota(String plan, int number) {
        return version(plan, number).get("limits").get(0).get("monthlyQuota").asLong();
    }

    private JsonNode version(String plan, int number) {
        for (JsonNode version : owner.ok(owner.get(plan)).get("versions")) {
            if (version.get("version").asInt() == number) {
                return version;
            }
        }
        throw new IllegalStateException("No version " + number);
    }
}

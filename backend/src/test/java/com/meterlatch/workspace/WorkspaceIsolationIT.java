package com.meterlatch.workspace;

import com.meterlatch.support.AdmissionFixture;
import com.meterlatch.support.AdmitHttpClient;
import com.meterlatch.support.ApiHttpClient;
import com.meterlatch.support.Operator;
import com.meterlatch.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static com.meterlatch.support.Operator.assignment;
import static com.meterlatch.support.Operator.customer;
import static com.meterlatch.support.Operator.limit;
import static com.meterlatch.support.Operator.limits;
import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceIsolationIT extends PostgresIntegrationTest {

    private static final String METER_JSON = "{\"key\":\"pages\",\"displayName\":\"Pages\",\"unitLabel\":\"pages\"}";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private AdmissionFixture fixture;

    private Operator alice;
    private Operator bob;

    @BeforeEach
    void setUp() {
        alice = Operator.register(mapper, port);
        bob = Operator.register(mapper, port);
    }

    @Test
    void anotherUserCannotSeeOrChangeAnythingEvenWithTheRightIds() {
        Setup setup = setUpProduct(alice, alice.createProject());

        for (String path : setup.readablePaths()) {
            assertThat(alice.get(path).status()).as("owner reads %s", path).isEqualTo(200);
            bob.refused(bob.get(path), 404, "NOT_FOUND");
        }
        assertAllWrites(bob, setup, 404, "NOT_FOUND");
        assertThat(bob.ok(bob.get("/api/v2/workspaces"))).isEmpty();
        assertThat(alice.ok(alice.get(setup.meter())).get("displayName").asString()).isEqualTo("Meter");
    }

    @Test
    void aViewerCanReadButNotChange() {
        Setup setup = setUpProduct(alice, alice.createProject());
        addViewer(setup.workspace(), bob);

        for (String path : setup.readablePaths()) {
            assertThat(bob.get(path).status()).as("viewer reads %s", path).isEqualTo(200);
        }
        assertAllWrites(bob, setup, 403, "FORBIDDEN");
    }

    @Test
    void idsFromAnotherProjectDoNotWorkEvenForTheSameOwner() {
        String workspace = alice.createWorkspace();
        Setup first = setUpProduct(alice, alice.createProject(workspace, "first"));
        String second = alice.createProject(workspace, "second");
        String secondCustomer = alice.createCustomer(second, "customer-1");

        alice.refused(alice.get(second + "/meters/" + lastSegment(first.meter())), 404, "NOT_FOUND");
        alice.refused(alice.get(second + "/plans/" + lastSegment(first.plan())), 404, "NOT_FOUND");
        alice.refused(alice.get(second + "/customers/" + lastSegment(first.customer())), 404, "NOT_FOUND");
        alice.refused(
                alice.post(secondCustomer + "/assignments", assignment(first.versionId(), "CURRENT")),
                404, "NOT_FOUND");
    }

    @Test
    void apiKeysAndPeopleCannotUseEachOthersApi() {
        String apiKey = "key-" + UUID.randomUUID();
        fixture.createTenant("Separate " + UUID.randomUUID(), apiKey, 5);
        ApiHttpClient http = new ApiHttpClient(mapper, port);
        AdmitHttpClient admit = new AdmitHttpClient(mapper, port);

        alice.refused(http.get(apiKey, "/api/v2/workspaces"), 401, "UNAUTHORIZED");
        alice.refused(http.get(null, "/api/v2/workspaces"), 401, "UNAUTHORIZED");
        assertThat(admit.admit(alice.token(), UUID.randomUUID().toString(), "api_calls", 1).status()).isEqualTo(401);
        assertThat(admit.admit(apiKey, UUID.randomUUID().toString(), "api_calls", 1).status()).isEqualTo(200);
    }

    @Test
    void anArchivedProjectIsReadOnlyUntilRestored() {
        String project = alice.createProject();
        alice.ok(alice.patch(project, "{\"archived\":true}"));

        alice.refused(alice.post(project + "/meters", METER_JSON), 409, "PROJECT_ARCHIVED");
        assertThat(alice.get(project + "/meters").status()).isEqualTo(200);

        alice.ok(alice.patch(project, "{\"archived\":false}"));
        alice.ok(alice.post(project + "/meters", METER_JSON));
    }

    @Test
    void workspacesPerUserAreCapped() {
        for (int i = 0; i < 5; i++) {
            alice.createWorkspace();
        }
        alice.refused(alice.post("/api/v2/workspaces", "{\"name\":\"One more\"}"), 409, "LIMIT_REACHED");
    }

    @Test
    void changesAreRecordedWithWhoMadeThem() {
        Setup setup = setUpProduct(alice, alice.createProject());

        List<String> actions = jdbcClient.sql("""
                        SELECT l.action FROM control.audit_log l
                        JOIN control.users u ON u.id = l.actor_user_id
                        WHERE l.project_id = :projectId AND u.email = :email
                        """)
                .param("projectId", UUID.fromString(lastSegment(setup.project())))
                .param("email", alice.email())
                .query(String.class)
                .list();

        assertThat(actions).containsExactlyInAnyOrder("PROJECT_CREATED", "METER_CREATED", "PLAN_CREATED",
                "PLAN_LIMITS_REPLACED", "PLAN_PUBLISHED", "CUSTOMER_CREATED", "PLAN_ASSIGNED");
    }

    private static Setup setUpProduct(Operator owner, String project) {
        String meterId = owner.createMeter(project, "api_calls");
        String versionId = owner.publishedVersion(project, "free", "api_calls", 100);
        String planId = Operator.id(owner.ok(owner.get(project + "/plans")).get("items").get(0));
        String customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(versionId, "CURRENT")));
        return new Setup(project, project + "/meters/" + meterId, project + "/plans/" + planId, versionId, customer);
    }

    private static void assertAllWrites(Operator operator, Setup setup, int status, String code) {
        String project = setup.project();
        String name = "{\"name\":\"Changed\"}";
        operator.refused(operator.patch(setup.workspace(), name), status, code);
        operator.refused(
                operator.post(setup.workspace() + "/projects", "{\"slug\":\"mine\",\"name\":\"Mine\"}"), status, code);
        operator.refused(operator.patch(project, name), status, code);
        operator.refused(operator.post(project + "/meters", METER_JSON), status, code);
        operator.refused(operator.patch(setup.meter(), "{\"displayName\":\"Changed\"}"), status, code);
        operator.refused(operator.post(project + "/plans", "{\"key\":\"pro\",\"name\":\"Pro\"}"), status, code);
        operator.refused(operator.patch(setup.plan(), name), status, code);
        operator.refused(operator.post(setup.plan() + "/versions", "{}"), status, code);
        operator.refused(
                operator.put(setup.plan() + "/versions/1/limits", limits(limit("api_calls", 9))), status, code);
        operator.refused(operator.post(setup.plan() + "/versions/1/publish", ""), status, code);
        operator.refused(operator.post(project + "/customers", customer("customer-2")), status, code);
        operator.refused(operator.patch(setup.customer(), "{\"disabled\":true}"), status, code);
        operator.refused(
                operator.post(setup.customer() + "/assignments", assignment(setup.versionId(), "NEXT")), status, code);
    }

    private void addViewer(String workspacePath, Operator viewer) {
        jdbcClient.sql("""
                        INSERT INTO control.workspace_memberships (workspace_id, user_id, role, created_at)
                        SELECT :workspaceId, id, 'VIEWER', now() FROM control.users WHERE email = :email
                        """)
                .param("workspaceId", UUID.fromString(lastSegment(workspacePath)))
                .param("email", viewer.email())
                .update();
    }

    private static String lastSegment(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private record Setup(String project, String meter, String plan, String versionId, String customer) {
        String workspace() {
            return project.substring(0, project.indexOf("/projects/"));
        }

        List<String> readablePaths() {
            return List.of(workspace(), workspace() + "/projects", project, project + "/meters", meter,
                    project + "/plans", plan, project + "/customers", customer, customer + "/assignments");
        }
    }
}

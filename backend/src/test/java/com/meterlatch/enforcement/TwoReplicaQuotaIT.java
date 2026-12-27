package com.meterlatch.enforcement;

import com.meterlatch.MeterLatchApplication;
import com.meterlatch.support.AdmitHttpClient.HttpResult;
import com.meterlatch.support.DeveloperApp;
import com.meterlatch.support.Operator;
import com.meterlatch.support.PostgresIntegrationTest;
import com.meterlatch.support.ProjectUsageCounts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.meterlatch.support.Operator.assignment;
import static com.meterlatch.support.Operator.limit;
import static org.assertj.core.api.Assertions.assertThat;

/** Two copies of the server share one database, so no limit may depend on memory inside a process. */
class TwoReplicaQuotaIT extends PostgresIntegrationTest {

    private static ConfigurableApplicationContext secondReplica;

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcClient jdbc;

    private Operator owner;
    private String project;
    private String customer;
    private List<DeveloperApp> replicas;

    @BeforeAll
    static void startSecondReplica() {
        secondReplica = new SpringApplicationBuilder(MeterLatchApplication.class)
                .profiles("test")
                .run(
                        "--server.port=0",
                        "--meterlatch.relay.enabled=false",
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--spring.data.redis.url=redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379),
                        "--spring.kafka.bootstrap-servers=" + KAFKA.getBootstrapServers()
                );
    }

    @AfterAll
    static void stopSecondReplica() {
        secondReplica.close();
    }

    @BeforeEach
    void setUp() {
        owner = Operator.register(mapper, port);
        project = owner.createProject();
        owner.createMeter(project, "api_calls");
        String version = owner.publishedVersion(project, "free", limit("api_calls", 30, 100_000));
        customer = owner.createCustomer(project, "customer-1");
        owner.ok(owner.post(customer + "/assignments", assignment(version, "CURRENT")));
        String key = owner.createKey(project, "\"ADMIT\"").secret();
        int secondPort = secondReplica.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
        assertThat(secondPort).isNotEqualTo(port);
        replicas = List.of(new DeveloperApp(mapper, port, key), new DeveloperApp(mapper, secondPort, key));
    }

    @Test
    void aHundredRequestsAcrossTwoServersNeverPassTheQuota() throws Exception {
        List<HttpResult> results = together(100, i -> replica(i).admit("customer-1", "api_calls", 1));

        assertThat(results).filteredOn(result -> result.status() == 200).hasSize(30);
        assertThat(results).filteredOn(result -> result.status() == 429).hasSize(70);
        assertThat(ProjectUsageCounts.of(jdbc, project)).isEqualTo(new ProjectUsageCounts(30, 30, 70, 0, 30));
    }

    @Test
    void theSameOperationSentToBothServersCountsOnce() throws Exception {
        List<HttpResult> results =
                together(20, i -> replica(i).admit("customer-1", "api_calls", 1, "shared-operation"));

        Set<JsonNode> answers = new HashSet<>();
        results.forEach(result -> answers.add(replica(0).ok(result)));
        assertThat(answers).hasSize(1);
        assertThat(results).filteredOn(result -> result.replayedHeader() == null).hasSize(1);
        assertThat(ProjectUsageCounts.of(jdbc, project)).isEqualTo(new ProjectUsageCounts(1, 1, 0, 0, 1));
    }

    @Test
    void disablingACustomerDuringTrafficLeavesConsistentTotals() throws Exception {
        List<HttpResult> results = together(40, i -> i == 20
                ? owner.patch(customer, "{\"disabled\":true}")
                : replica(i).admit("customer-1", "api_calls", 1));

        long accepted = results.stream().filter(result -> result.body().contains("ACCEPTED")).count();
        assertThat(results).allMatch(result -> Set.of(200, 403, 429).contains(result.status()));
        ProjectUsageCounts counts = ProjectUsageCounts.of(jdbc, project);
        assertThat(counts.used()).isEqualTo(accepted).isEqualTo(counts.outbox()).isLessThanOrEqualTo(30);
        replica(0).refused(replica(1).admit("customer-1", "api_calls", 1), 403, "CUSTOMER_DISABLED");
    }

    private DeveloperApp replica(int request) {
        return replicas.get(request % replicas.size());
    }

    private static List<HttpResult> together(int count, Request request) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            List<Future<HttpResult>> pending = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int index = i;
                Callable<HttpResult> call = () -> {
                    start.await();
                    return request.send(index);
                };
                pending.add(pool.submit(call));
            }
            start.countDown();
            List<HttpResult> results = new ArrayList<>();
            for (Future<HttpResult> result : pending) {
                results.add(result.get());
            }
            return results;
        }
    }

    private interface Request {
        HttpResult send(int index);
    }
}

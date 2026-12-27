package com.meterlatch.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class PostgresIntegrationTest {

    @ServiceConnection
    public static final PostgreSQLContainer POSTGRES = startPostgres();

    @ServiceConnection(name = "redis")
    public static final GenericContainer<?> REDIS = startRedis();

    @ServiceConnection
    public static final KafkaContainer KAFKA = startKafka();

    private static PostgreSQLContainer startPostgres() {
        PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17.12");
        postgres.start();
        return postgres;
    }

    private static GenericContainer<?> startRedis() {
        GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7.4.12"))
                .withExposedPorts(6379);
        redis.start();
        return redis;
    }

    private static KafkaContainer startKafka() {
        KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:4.4.0"));
        kafka.start();
        return kafka;
    }
}

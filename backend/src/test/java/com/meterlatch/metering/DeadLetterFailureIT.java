package com.meterlatch.metering;

import com.meterlatch.support.PostgresIntegrationTest;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;

class DeadLetterFailureIT extends PostgresIntegrationTest {

    private static final String GROUP = "meterlatch-metering-v1";
    private static final String DLT = "usage.accepted.dlt.v1";

    // Spring Boot declares the bean as KafkaTemplate<?, ?>, and bean overrides match generics strictly.
    @MockitoSpyBean
    private KafkaTemplate<?, ?> spiedTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void failedDeadLetterPublishDoesNotCommitTheOriginalOffset() throws Exception {
        KafkaTemplate<String, String> kafkaTemplate = (KafkaTemplate<String, String>) spiedTemplate;
        AtomicBoolean dltDown = new AtomicBoolean(true);
        AtomicInteger failedPublishes = new AtomicInteger();
        AtomicInteger successfulPublishes = new AtomicInteger();
        doAnswer(invocation -> {
            if (dltDown.get()) {
                failedPublishes.incrementAndGet();
                return CompletableFuture.failedFuture(new KafkaException("injected DLT failure"));
            }
            successfulPublishes.incrementAndGet();
            return invocation.callRealMethod();
        }).when(kafkaTemplate).send(ArgumentMatchers.<ProducerRecord<String, String>>argThat(
                record -> record != null && DLT.equals(record.topic())
        ));

        RecordMetadata sent = kafkaTemplate.send("usage.accepted.v1", "dlt-failure", "{\"schemaVersion\":98}")
                .get(10, TimeUnit.SECONDS)
                .getRecordMetadata();
        TopicPartition partition = new TopicPartition(sent.topic(), sent.partition());

        try (Admin admin = Admin.create(
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            await().atMost(Duration.ofSeconds(20)).until(() -> failedPublishes.get() >= 2);
            assertThat(committedOffset(admin, partition)).isLessThanOrEqualTo(sent.offset());

            dltDown.set(false);
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                    assertThat(committedOffset(admin, partition)).isGreaterThan(sent.offset()));
        }
        assertThat(successfulPublishes.get()).isEqualTo(1);
    }

    private static long committedOffset(Admin admin, TopicPartition partition) throws Exception {
        OffsetAndMetadata committed = admin.listConsumerGroupOffsets(GROUP)
                .partitionsToOffsetAndMetadata()
                .get(10, TimeUnit.SECONDS)
                .get(partition);
        return committed == null ? 0 : committed.offset();
    }
}

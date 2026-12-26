package com.meterlatch.outbox;

import com.meterlatch.common.MeterLatchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int MAX_ERROR_LENGTH = 240;

    private final MeterLatchProperties properties;
    private final OutboxRelayRepository relayRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public OutboxRelay(
            MeterLatchProperties properties,
            OutboxRelayRepository relayRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.properties = properties;
        this.relayRepository = relayRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${meterlatch.relay.poll-ms:500}")
    public void publishPending() {
        if (!properties.relay().enabled()) {
            return;
        }
        Instant now = clock.instant();
        Instant leaseExpiresAt = now.plusSeconds(properties.relay().leaseSeconds());
        List<ClaimedOutboxRecord> claimed = transactionTemplate.execute(status ->
                relayRepository.claimBatch(properties.relay().batchSize(), now, leaseExpiresAt)
        );
        if (claimed == null || claimed.isEmpty()) {
            return;
        }
        for (ClaimedOutboxRecord record : claimed) {
            publishOne(record);
        }
    }

    private void publishOne(ClaimedOutboxRecord record) {
        try {
            kafkaTemplate.send(record.topic(), record.partitionKey(), record.payload())
                    .get(properties.relay().publishTimeoutMs(), TimeUnit.MILLISECONDS);
            boolean marked = Boolean.TRUE.equals(transactionTemplate.execute(status ->
                    relayRepository.markPublished(record.id(), record.leaseToken(), clock.instant())
            ));
            if (!marked) {
                log.warn("Outbox publish ack lost lease eventId={} publicationId={}", record.eventId(), record.id());
            }
        } catch (Exception ex) {
            Instant nextAttempt = clock.instant().plusSeconds(backoffSeconds(record.attempts()));
            String summary = sanitize(ex);
            transactionTemplate.executeWithoutResult(status ->
                    relayRepository.reschedule(record.id(), record.leaseToken(), nextAttempt, summary)
            );
            log.warn("Outbox publish failed eventId={} publicationId={} reason={}", record.eventId(), record.id(), summary);
        }
    }

    private int backoffSeconds(int attempts) {
        int exp = Math.min(properties.relay().maxBackoffSeconds(), 1 << Math.min(attempts, 5));
        return Math.max(1, exp);
    }

    private static String sanitize(Exception ex) {
        String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        String compact = message.replaceAll("\\s+", " ").trim();
        if (compact.length() <= MAX_ERROR_LENGTH) {
            return compact;
        }
        return compact.substring(0, MAX_ERROR_LENGTH);
    }
}

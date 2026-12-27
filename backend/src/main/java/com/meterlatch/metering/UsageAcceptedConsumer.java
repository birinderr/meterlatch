package com.meterlatch.metering;

import com.meterlatch.outbox.ProjectUsageEvent;
import com.meterlatch.outbox.UsageAcceptedEvent;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class UsageAcceptedConsumer {

    private static final Logger log = LoggerFactory.getLogger(UsageAcceptedConsumer.class);

    private final UsageEventValidator validator;
    private final MeteringService meteringService;
    private final ProjectUsageEventParser projectEventParser;
    private final ProjectMeteringService projectMeteringService;

    public UsageAcceptedConsumer(
            UsageEventValidator validator,
            MeteringService meteringService,
            ProjectUsageEventParser projectEventParser,
            ProjectMeteringService projectMeteringService
    ) {
        this.validator = validator;
        this.meteringService = meteringService;
        this.projectEventParser = projectEventParser;
        this.projectMeteringService = projectMeteringService;
    }

    @KafkaListener(
            topics = "${meterlatch.outbox.topic}",
            groupId = "${meterlatch.kafka.consumer-group}"
    )
    public void onMessage(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        Optional<ProjectUsageEvent> projectEvent = projectEventParser.parseIfVersion2(record.value());
        if (projectEvent.isPresent()) {
            projectMeteringService.apply(projectEvent.get());
            acknowledgment.acknowledge();
            return;
        }
        UsageAcceptedEvent event = validator.parse(record.value());
        meteringService.apply(event);
        acknowledgment.acknowledge();
        log.info("Acknowledged usage event after ledger commit eventId={}", event.eventId());
    }
}

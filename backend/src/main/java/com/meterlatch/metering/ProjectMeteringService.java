package com.meterlatch.metering;

import com.meterlatch.outbox.ProjectUsageEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/** Counts each accepted event once, however many times Kafka delivers it. */
@Service
public class ProjectMeteringService {

    private static final Logger log = LoggerFactory.getLogger(ProjectMeteringService.class);

    private final ProjectUsageRepository usageRepository;
    private final MeteringCommitGuard commitGuard;
    private final Clock clock;

    public ProjectMeteringService(
            ProjectUsageRepository usageRepository,
            MeteringCommitGuard commitGuard,
            Clock clock
    ) {
        this.usageRepository = usageRepository;
        this.commitGuard = commitGuard;
        this.clock = clock;
    }

    @Transactional
    public void apply(ProjectUsageEvent event) {
        if (!usageRepository.matchesReceipt(event)) {
            throw new InvalidUsageEventException("Event does not match an accepted request");
        }
        Instant now = clock.instant();
        if (!usageRepository.insertIfAbsent(event, now)) {
            usageRepository.recordDuplicate(event);
            log.info("Duplicate usage event ignored eventId={}", event.eventId());
            return;
        }
        commitGuard.afterLedgerInserted();
        long total = usageRepository.addToProjection(event, now);
        usageRepository.addToDay(event);
        usageRepository.createAlerts(event, total, now);
    }
}

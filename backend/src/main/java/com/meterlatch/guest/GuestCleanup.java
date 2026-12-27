package com.meterlatch.guest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Deletes a finished guest visit after a grace period, so a late event cannot bring it back. */
@Component
@GuestEnabled
public class GuestCleanup {

    private static final Logger log = LoggerFactory.getLogger(GuestCleanup.class);

    private final GuestProperties properties;
    private final GuestRepository guests;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public GuestCleanup(
            GuestProperties properties,
            GuestRepository guests,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.properties = properties;
        this.guests = guests;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${meterlatch.guest.cleanup-ms:60000}")
    public void deleteExpired() {
        Instant cutoff = clock.instant().minus(Duration.ofMinutes(properties.cleanupGraceMinutes()));
        Integer deleted = transaction.execute(status -> {
            List<UUID> expired = guests.lockExpired(cutoff, properties.cleanupBatchSize());
            expired.forEach(guests::deleteWorkspace);
            return expired.size();
        });
        if (deleted != null && deleted > 0) {
            log.info("Deleted {} expired guest workspaces", deleted);
        }
    }
}

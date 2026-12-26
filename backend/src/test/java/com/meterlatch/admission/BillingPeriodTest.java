package com.meterlatch.admission;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class BillingPeriodTest {

    @Test
    void usesUtcCalendarMonthWithExclusiveEnd() {
        BillingPeriod period = BillingPeriod.containing(Instant.parse("2026-12-27T21:30:00Z"));

        assertThat(period.start()).isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
        assertThat(period.end()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(period.yearMonth()).isEqualTo("2026-12");
    }

    @Test
    void rollsAtExactMonthBoundary() {
        BillingPeriod january = BillingPeriod.containing(Instant.parse("2027-01-01T00:00:00Z"));

        assertThat(january.start()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(january.end()).isEqualTo(Instant.parse("2027-02-01T00:00:00Z"));
    }
}

package com.meterlatch.admission;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;

public record BillingPeriod(Instant start, Instant end) {

    public static BillingPeriod containing(Instant instant) {
        YearMonth month = YearMonth.from(instant.atZone(ZoneOffset.UTC));
        Instant start = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end = month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return new BillingPeriod(start, end);
    }

    public String yearMonth() {
        YearMonth month = YearMonth.from(start.atZone(ZoneOffset.UTC));
        return month.toString();
    }
}

package com.meterlatch.admission;

import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

public final class PeriodParser {

    private PeriodParser() {
    }

    public static BillingPeriod resolve(String period, Clock clock) {
        if (period == null || period.isBlank()) {
            return BillingPeriod.containing(clock.instant());
        }
        try {
            YearMonth month = YearMonth.parse(period);
            return BillingPeriod.containing(month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant());
        } catch (DateTimeParseException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_REQUEST, "period must use YYYY-MM");
        }
    }
}

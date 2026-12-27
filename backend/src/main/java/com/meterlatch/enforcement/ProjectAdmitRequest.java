package com.meterlatch.enforcement;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** {@code customerId} is the developer's own ID for the customer, not a MeterLatch ID. */
public record ProjectAdmitRequest(
        @NotBlank @Size(max = 128) String customerId,
        @NotBlank @Size(max = 63) String meterKey,
        @NotNull @Min(1) @Max(MAX_UNITS) Integer units
) {
    public static final int MAX_UNITS = 1_000;
}

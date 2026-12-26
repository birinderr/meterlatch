package com.meterlatch.admission;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record AdmitRequest(
        @NotBlank String feature,
        @NotNull @Min(1) @Max(100) Integer units
) {
}

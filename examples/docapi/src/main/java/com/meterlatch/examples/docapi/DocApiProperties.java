package com.meterlatch.examples.docapi;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

@Validated
@ConfigurationProperties("docapi")
public record DocApiProperties(
        @NotBlank String meterlatchUrl,
        @NotBlank String meterlatchKey,
        @NotEmpty List<@NotBlank String> customers
) {
}

package com.meterlatch.examples.docapi;

import com.meterlatch.client.AdmitResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

@RestController
public class TextController {

    static final String METER = "document_analyses";

    private final CustomerTokens customers;
    private final UsageGate usage;

    public TextController(CustomerTokens customers, UsageGate usage) {
        this.customers = customers;
        this.usage = usage;
    }

    /** Checks the request, then the allowance, and only then does the work. */
    @PostMapping("/v1/text/analyze")
    public AnalysisResponse analyze(
            @RequestHeader(name = "Authorization", required = false) String authorization,
            @RequestHeader("Idempotency-Key") String requestKey,
            @Valid @RequestBody AnalyzeRequest request
    ) {
        String customerId = customers.customerFor(authorization)
                .orElseThrow(() -> new DocApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_REQUIRED", "Unknown token"));

        return switch (usage.admit(customerId, METER, 1, operationId(requestKey, request.text()))) {
            case AdmitResult.Accepted accepted ->
                    new AnalysisResponse(TextAnalysis.of(request.text()), accepted.remainingUnits());
            case AdmitResult.QuotaExceeded refused -> throw new DocApiException(
                    HttpStatus.TOO_MANY_REQUESTS, "MONTHLY_LIMIT_REACHED",
                    "You have used all of this month's analyses",
                    Duration.between(Instant.now(), refused.resetsAt()));
            case AdmitResult.RateLimited refused -> throw new DocApiException(
                    HttpStatus.TOO_MANY_REQUESTS, "TOO_FAST", "Please slow down", refused.retryAfter());
        };
    }

    /** Includes the text, so reusing a request key for different text is new work and is counted. */
    static String operationId(String requestKey, String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(requestKey.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(text.getBytes(StandardCharsets.UTF_8));
            return "analyze-" + HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    public record AnalyzeRequest(@NotBlank @Size(max = 20_000) String text) {
    }

    /** {@code remainingThisMonth} is the number right after this piece of work was first counted. */
    public record AnalysisResponse(TextAnalysis analysis, long remainingThisMonth) {
    }
}

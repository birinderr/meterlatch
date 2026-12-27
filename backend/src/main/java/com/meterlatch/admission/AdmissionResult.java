package com.meterlatch.admission;

import com.meterlatch.common.ApiError;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

public record AdmissionResult(
        HttpStatus status,
        Object body,
        boolean replayed,
        Integer retryAfterSeconds
) {
    public static AdmissionResult accepted(AdmitResponse body, boolean replayed) {
        return new AdmissionResult(HttpStatus.OK, body, replayed, null);
    }

    public static AdmissionResult quotaExceeded(ApiError error, boolean replayed) {
        return new AdmissionResult(HttpStatus.TOO_MANY_REQUESTS, error, replayed, error.retryAfterSeconds());
    }

    public static AdmissionResult rateLimited(ApiError error) {
        return new AdmissionResult(HttpStatus.TOO_MANY_REQUESTS, error, false, error.retryAfterSeconds());
    }

    public ResponseEntity<Object> toResponse() {
        HttpHeaders headers = new HttpHeaders();
        if (replayed) {
            headers.add("Idempotency-Replayed", "true");
        }
        if (retryAfterSeconds != null) {
            headers.add(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        }
        return new ResponseEntity<>(body, headers, status);
    }
}

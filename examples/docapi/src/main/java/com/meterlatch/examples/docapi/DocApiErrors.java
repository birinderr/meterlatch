package com.meterlatch.examples.docapi;

import com.meterlatch.client.MeterLatchRequestException;
import com.meterlatch.client.MeterLatchUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Set;

/** Customers see DocAPI's own errors. MeterLatch's details go to the log. */
@RestControllerAdvice
class DocApiErrors {

    private static final Logger log = LoggerFactory.getLogger(DocApiErrors.class);
    private static final Set<String> CUSTOMER_CANNOT_USE_IT =
            Set.of("CUSTOMER_NOT_FOUND", "CUSTOMER_DISABLED", "NO_ACTIVE_PLAN", "METER_NOT_ENTITLED");

    @ExceptionHandler
    ResponseEntity<ErrorBody> handle(DocApiException ex) {
        HttpHeaders headers = new HttpHeaders();
        if (ex.retryAfter() != null) {
            headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, ex.retryAfter().toSeconds())));
        }
        return new ResponseEntity<>(new ErrorBody(ex.code(), ex.getMessage()), headers, ex.status());
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class,
            MissingRequestHeaderException.class
    })
    ResponseEntity<ErrorBody> handleInvalid(Exception ex) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                "Send an Idempotency-Key header and a text of 1 to 20000 characters");
    }

    @ExceptionHandler
    ResponseEntity<ErrorBody> handle(MeterLatchRequestException ex) {
        if (CUSTOMER_CANNOT_USE_IT.contains(ex.code())) {
            log.warn("Customer cannot use the product: {}", ex.code());
            return error(HttpStatus.FORBIDDEN, "NOT_IN_YOUR_PLAN", "Your account does not include text analysis");
        }
        log.error("MeterLatch refused our request; check the key and the setup", ex);
        return unavailable();
    }

    /** Fails closed: without an answer, DocAPI does not give the work away. */
    @ExceptionHandler
    ResponseEntity<ErrorBody> handle(MeterLatchUnavailableException ex) {
        log.error("MeterLatch is unavailable", ex);
        return unavailable();
    }

    private static ResponseEntity<ErrorBody> unavailable() {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "TRY_AGAIN",
                "Try again shortly with the same Idempotency-Key; you will not be charged twice");
    }

    private static ResponseEntity<ErrorBody> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ErrorBody(code, message));
    }

    record ErrorBody(String code, String message) {
    }
}

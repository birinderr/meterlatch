package com.meterlatch.examples.docapi;

import org.springframework.http.HttpStatus;

import java.time.Duration;

class DocApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Duration retryAfter;

    DocApiException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    DocApiException(HttpStatus status, String code, String message, Duration retryAfter) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryAfter = retryAfter;
    }

    HttpStatus status() {
        return status;
    }

    String code() {
        return code;
    }

    /** Null when waiting would not help. */
    Duration retryAfter() {
        return retryAfter;
    }
}

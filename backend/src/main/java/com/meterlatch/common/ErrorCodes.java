package com.meterlatch.common;

public final class ErrorCodes {

    public static final String INVALID_REQUEST = "INVALID_REQUEST";
    public static final String UNAUTHORIZED = "UNAUTHORIZED";
    public static final String FORBIDDEN = "FORBIDDEN";
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";
    public static final String RATE_LIMITED = "RATE_LIMITED";
    public static final String QUOTA_EXCEEDED = "QUOTA_EXCEEDED";
    public static final String DEPENDENCY_UNAVAILABLE = "DEPENDENCY_UNAVAILABLE";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String RUN_IN_PROGRESS = "RUN_IN_PROGRESS";
    public static final String DEMO_LIMIT_REACHED = "DEMO_LIMIT_REACHED";

    private ErrorCodes() {
    }
}

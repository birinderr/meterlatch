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

    public static final String INVALID_CREDENTIAL = "INVALID_CREDENTIAL";
    public static final String REGISTRATION_CLOSED = "REGISTRATION_CLOSED";
    public static final String ALREADY_EXISTS = "ALREADY_EXISTS";
    public static final String LIMIT_REACHED = "LIMIT_REACHED";
    public static final String PROJECT_ARCHIVED = "PROJECT_ARCHIVED";
    public static final String METER_IN_USE = "METER_IN_USE";
    public static final String METER_ARCHIVED = "METER_ARCHIVED";
    public static final String PLAN_ARCHIVED = "PLAN_ARCHIVED";
    public static final String DRAFT_EXISTS = "DRAFT_EXISTS";
    public static final String VERSION_PUBLISHED = "VERSION_PUBLISHED";
    public static final String VERSION_NOT_PUBLISHED = "VERSION_NOT_PUBLISHED";
    public static final String PLAN_HAS_NO_LIMITS = "PLAN_HAS_NO_LIMITS";
    public static final String CUSTOMER_DISABLED = "CUSTOMER_DISABLED";
    public static final String PLAN_ALREADY_ACTIVE = "PLAN_ALREADY_ACTIVE";
    public static final String INSUFFICIENT_SCOPE = "INSUFFICIENT_SCOPE";
    public static final String CUSTOMER_NOT_FOUND = "CUSTOMER_NOT_FOUND";
    public static final String METER_NOT_FOUND = "METER_NOT_FOUND";
    public static final String NO_ACTIVE_PLAN = "NO_ACTIVE_PLAN";
    public static final String METER_NOT_ENTITLED = "METER_NOT_ENTITLED";

    private ErrorCodes() {
    }
}

package com.meterlatch.client;

/** The server refused the request itself: a wrong key, an unknown customer, no plan, and so on. */
public final class MeterLatchRequestException extends MeterLatchException {

    private final int status;
    private final String code;

    MeterLatchRequestException(int status, String code, String message) {
        super(message + " (" + status + " " + code + ")", null);
        this.status = status;
        this.code = code;
    }

    public int status() {
        return status;
    }

    /** The server's error code, for example {@code NO_ACTIVE_PLAN}. */
    public String code() {
        return code;
    }
}

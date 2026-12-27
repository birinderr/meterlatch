package com.meterlatch.client;

/** Base type for everything the client throws. */
public abstract class MeterLatchException extends RuntimeException {

    MeterLatchException(String message, Throwable cause) {
        super(message, cause);
    }
}

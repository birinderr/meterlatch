package com.meterlatch.client;

/**
 * No usable answer arrived, so the units may or may not have been counted. Do not do the work.
 * Sending the same operation ID again is safe and returns the real answer.
 */
public final class MeterLatchUnavailableException extends MeterLatchException {

    MeterLatchUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}

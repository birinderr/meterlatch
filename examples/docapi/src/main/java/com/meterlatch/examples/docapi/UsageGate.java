package com.meterlatch.examples.docapi;

import com.meterlatch.client.AdmitResult;

/** The one question DocAPI asks before it does paid work. */
@FunctionalInterface
public interface UsageGate {

    AdmitResult admit(String customerId, String meterKey, int units, String operationId);
}

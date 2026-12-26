package com.meterlatch.admission;

/**
 * Test seam used to inject a failure after quota mutation and before commit.
 */
public interface AdmissionCommitGuard {

    void afterQuotaReserved();
}

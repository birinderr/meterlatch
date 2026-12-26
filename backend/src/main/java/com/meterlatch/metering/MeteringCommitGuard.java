package com.meterlatch.metering;

/**
 * Test seam used to inject a failure after ledger insert and before commit.
 */
public interface MeteringCommitGuard {

    void afterLedgerInserted();
}

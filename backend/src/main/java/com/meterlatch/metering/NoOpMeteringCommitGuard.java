package com.meterlatch.metering;

import org.springframework.stereotype.Component;

@Component
public class NoOpMeteringCommitGuard implements MeteringCommitGuard {

    @Override
    public void afterLedgerInserted() {
        // Production path has no injected failure.
    }
}

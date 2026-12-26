package com.meterlatch.admission;

import org.springframework.stereotype.Component;

@Component
public class NoOpAdmissionCommitGuard implements AdmissionCommitGuard {

    @Override
    public void afterQuotaReserved() {
        // Production path has no injected failure.
    }
}

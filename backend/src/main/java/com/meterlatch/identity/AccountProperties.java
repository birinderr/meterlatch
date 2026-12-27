package com.meterlatch.identity;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Account policy and per-owner caps. Registration is closed unless a deployment opens it. */
@ConfigurationProperties(prefix = "meterlatch.accounts")
public record AccountProperties(
        boolean registrationEnabled,
        int sessionTtlMinutes,
        int maxLoginAttemptsPerAccount,
        int maxLoginAttemptsTotal,
        int loginWindowSeconds,
        int maxRegistrationsPerHour,
        int maxWorkspacesPerUser,
        int maxProjectsPerWorkspace,
        int maxMetersPerProject,
        int maxPlansPerProject,
        int maxVersionsPerPlan,
        int maxCustomersPerProject,
        int maxActiveKeysPerProject
) {
}

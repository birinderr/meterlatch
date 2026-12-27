package com.meterlatch.guest;

import com.meterlatch.identity.AccountProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Account caps, or the smaller guest caps when the workspace belongs to a visitor. */
@Component
public class WorkspaceLimits {

    private final AccountProperties accounts;
    private final ObjectProvider<GuestProperties> guests;
    private final ObjectProvider<GuestRepository> guestRepository;

    public WorkspaceLimits(
            AccountProperties accounts,
            ObjectProvider<GuestProperties> guests,
            ObjectProvider<GuestRepository> guestRepository
    ) {
        this.accounts = accounts;
        this.guests = guests;
        this.guestRepository = guestRepository;
    }

    public boolean guestUser(UUID userId) {
        GuestRepository repository = guestRepository.getIfAvailable();
        return repository != null && repository.isGuestUser(userId);
    }

    public boolean guest(UUID workspaceId) {
        GuestRepository repository = guestRepository.getIfAvailable();
        return repository != null && repository.isGuest(workspaceId);
    }

    public int maxWorkspaces(UUID workspaceId) {
        return guest(workspaceId) ? 1 : accounts.maxWorkspacesPerUser();
    }

    public int maxProjects(UUID workspaceId) {
        return guest(workspaceId) ? guests.getObject().maxProjects() : accounts.maxProjectsPerWorkspace();
    }

    public int maxMeters(UUID workspaceId) {
        return guest(workspaceId) ? guests.getObject().maxMeters() : accounts.maxMetersPerProject();
    }

    public int maxPlans(UUID workspaceId) {
        return guest(workspaceId) ? guests.getObject().maxPlans() : accounts.maxPlansPerProject();
    }

    public int maxVersions(UUID workspaceId) {
        return guest(workspaceId) ? guests.getObject().maxVersions() : accounts.maxVersionsPerPlan();
    }

    public int maxCustomers(UUID workspaceId) {
        return guest(workspaceId) ? guests.getObject().maxCustomers() : accounts.maxCustomersPerProject();
    }

    public int maxKeys(UUID workspaceId) {
        return guest(workspaceId) ? guests.getObject().maxActiveKeys() : accounts.maxActiveKeysPerProject();
    }

    /** Guests cannot set a monthly limit a free host could not serve. */
    public void requireGuestPlan(UUID workspaceId, long quota, int requests, int windowSeconds) {
        if (!guest(workspaceId)) {
            return;
        }
        if (quota > 1_000 || requests > 120 || windowSeconds > 60) {
            throw com.meterlatch.common.ApiException.invalid(
                    "A guest plan can allow at most 1,000 units a month and 120 requests a minute");
        }
    }
}

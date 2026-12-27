package com.meterlatch.catalog;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.audit.AuditLog;
import com.meterlatch.catalog.MeterRepository.MeterView;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.AccountProperties;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.workspace.ProjectScope;
import com.meterlatch.workspace.WorkspaceAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

@Service
public class MeterService {

    private final com.meterlatch.guest.WorkspaceLimits limits;
    private final MeterRepository meterRepository;
    private final WorkspaceAccess access;
    private final AuditLog auditLog;
    private final Clock clock;

    public MeterService(
            com.meterlatch.guest.WorkspaceLimits limits,
            MeterRepository meterRepository,
            WorkspaceAccess access,
            AuditLog auditLog,
            Clock clock
    ) {
        this.limits = limits;
        this.meterRepository = meterRepository;
        this.access = access;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    public PageResponse<MeterView> list(OperatorPrincipal operator, UUID workspaceId, UUID projectId, Paging paging) {
        ProjectScope scope = access.forReading(operator, workspaceId, projectId);
        return new PageResponse<>(
                meterRepository.list(scope.projectId(), paging),
                paging.page(),
                paging.size(),
                meterRepository.count(scope.projectId())
        );
    }

    public MeterView get(OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID meterId) {
        return require(access.forReading(operator, workspaceId, projectId), meterId);
    }

    @Transactional
    public MeterView create(
            OperatorPrincipal operator,
            UUID workspaceId,
            UUID projectId,
            String key,
            String displayName,
            String unitLabel
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        if (meterRepository.count(projectId) >= limits.maxMeters(workspaceId)) {
            throw ApiException.conflict(
                    ErrorCodes.LIMIT_REACHED,
                    "A project can have at most " + limits.maxMeters(workspaceId) + " meters"
            );
        }
        UUID id = UUID.randomUUID();
        if (!meterRepository.insert(id, projectId, key, displayName.trim(), unitLabel.trim(), clock.instant())) {
            throw ApiException.conflict(ErrorCodes.ALREADY_EXISTS, "A meter with this key already exists");
        }
        auditLog.record(workspaceId, projectId, scope.actorId(), "METER_CREATED", id, key);
        return require(scope, id);
    }

    @Transactional
    public MeterView update(
            OperatorPrincipal operator,
            UUID workspaceId,
            UUID projectId,
            UUID meterId,
            String displayName,
            String unitLabel,
            Boolean archived
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        MeterView current = require(scope, meterId);
        if (Boolean.TRUE.equals(archived) && current.active()) {
            requireUnassigned(projectId, meterId);
        }
        String nextStatus = archived == null ? current.status() : (archived ? "ARCHIVED" : "ACTIVE");
        meterRepository.update(
                projectId,
                meterId,
                displayName == null ? current.displayName() : displayName.trim(),
                unitLabel == null ? current.unitLabel() : unitLabel.trim(),
                nextStatus
        );
        auditLog.record(workspaceId, projectId, scope.actorId(), "METER_UPDATED", meterId,
                current.key() + ", " + nextStatus);
        return require(scope, meterId);
    }

    private void requireUnassigned(UUID projectId, UUID meterId) {
        if (meterRepository.isAssigned(projectId, meterId, BillingPeriod.containing(clock.instant()).start())) {
            throw ApiException.conflict(
                    ErrorCodes.METER_IN_USE,
                    "Customers are on a plan that uses this meter, so it cannot be archived"
            );
        }
    }

    private MeterView require(ProjectScope scope, UUID meterId) {
        return meterRepository.find(scope.projectId(), meterId)
                .orElseThrow(() -> ApiException.notFound("Meter was not found"));
    }
}

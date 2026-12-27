package com.meterlatch.catalog;

import com.meterlatch.audit.AuditLog;
import com.meterlatch.catalog.MeterRepository.MeterView;
import com.meterlatch.catalog.PlanCatalogController.LimitRequest;
import com.meterlatch.catalog.PlanCatalogRepository.LimitRow;
import com.meterlatch.catalog.PlanCatalogRepository.PlanSummary;
import com.meterlatch.catalog.PlanCatalogRepository.VersionRow;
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
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Plans and their versions. A draft can be edited; a published version never changes, because
 * customers are assigned to that exact version. Changing a plan means publishing a new one.
 */
@Service
public class PlanCatalogService {

    private final com.meterlatch.guest.WorkspaceLimits limits;
    private final PlanCatalogRepository planRepository;
    private final MeterRepository meterRepository;
    private final WorkspaceAccess access;
    private final AuditLog auditLog;
    private final Clock clock;

    public PlanCatalogService(
            com.meterlatch.guest.WorkspaceLimits limits,
            PlanCatalogRepository planRepository,
            MeterRepository meterRepository,
            WorkspaceAccess access,
            AuditLog auditLog,
            Clock clock
    ) {
        this.limits = limits;
        this.planRepository = planRepository;
        this.meterRepository = meterRepository;
        this.access = access;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    public PageResponse<PlanSummary> list(OperatorPrincipal operator, UUID workspaceId, UUID projectId, Paging paging) {
        access.forReading(operator, workspaceId, projectId);
        return new PageResponse<>(
                planRepository.listPlans(projectId, paging),
                paging.page(),
                paging.size(),
                planRepository.countPlans(projectId)
        );
    }

    public PlanDetails get(OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID planId) {
        access.forReading(operator, workspaceId, projectId);
        return details(projectId, planId);
    }

    /** A new plan starts with an empty draft, version 1. */
    @Transactional
    public PlanDetails create(OperatorPrincipal operator, UUID workspaceId, UUID projectId, String key, String name) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        if (planRepository.countPlans(projectId) >= limits.maxPlans(workspaceId)) {
            throw ApiException.conflict(
                    ErrorCodes.LIMIT_REACHED,
                    "A project can have at most " + limits.maxPlans(workspaceId) + " plans"
            );
        }
        UUID planId = UUID.randomUUID();
        if (!planRepository.insertPlan(planId, projectId, key, name.trim(), clock.instant())) {
            throw ApiException.conflict(ErrorCodes.ALREADY_EXISTS, "A plan with this key already exists");
        }
        planRepository.insertDraft(UUID.randomUUID(), projectId, planId, 1, clock.instant());
        auditLog.record(workspaceId, projectId, scope.actorId(), "PLAN_CREATED", planId, key);
        return details(projectId, planId);
    }

    /** Archiving stops new assignments. Customers already on the plan keep it. */
    @Transactional
    public PlanDetails update(
            OperatorPrincipal operator,
            UUID workspaceId,
            UUID projectId,
            UUID planId,
            String name,
            Boolean archived
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        PlanSummary current = requirePlan(projectId, planId);
        String nextName = name == null ? current.name() : name.trim();
        String nextStatus = archived == null ? current.status() : (archived ? "ARCHIVED" : "ACTIVE");
        planRepository.updatePlan(projectId, planId, nextName, nextStatus);
        auditLog.record(workspaceId, projectId, scope.actorId(), "PLAN_UPDATED", planId,
                current.key() + ", " + nextStatus);
        return details(projectId, planId);
    }

    /** Starts the next draft, optionally copying limits from an earlier version of the same plan. */
    @Transactional
    public PlanDetails createDraft(
            OperatorPrincipal operator,
            UUID workspaceId,
            UUID projectId,
            UUID planId,
            Integer cloneFromVersion
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        requireActivePlan(projectId, planId);
        List<VersionRow> versions = planRepository.findVersions(projectId, planId);
        if (versions.stream().anyMatch(VersionRow::draft)) {
            throw ApiException.conflict(ErrorCodes.DRAFT_EXISTS, "This plan already has a draft; edit or publish it");
        }
        if (versions.size() >= limits.maxVersions(workspaceId)) {
            throw ApiException.conflict(
                    ErrorCodes.LIMIT_REACHED,
                    "A plan can have at most " + limits.maxVersions(workspaceId) + " versions"
            );
        }
        int nextVersion = versions.stream().mapToInt(VersionRow::version).max().orElse(0) + 1;
        UUID draftId = UUID.randomUUID();
        planRepository.insertDraft(draftId, projectId, planId, nextVersion, clock.instant());
        if (cloneFromVersion != null) {
            copyLimits(projectId, requireVersion(versions, cloneFromVersion).id(), draftId);
        }
        auditLog.record(workspaceId, projectId, scope.actorId(), "PLAN_DRAFT_CREATED", draftId,
                planName(projectId, planId) + " v" + nextVersion);
        return details(projectId, planId);
    }

    @Transactional
    public PlanDetails replaceLimits(
            OperatorPrincipal operator,
            UUID workspaceId,
            UUID projectId,
            UUID planId,
            int version,
            List<LimitRequest> requested
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        requireActivePlan(projectId, planId);
        VersionRow draft = requireDraft(projectId, planId, version);
        long distinctMeters = requested.stream().map(LimitRequest::meterKey).distinct().count();
        if (distinctMeters != requested.size()) {
            throw ApiException.invalid("Each meter can appear only once in a plan");
        }
        planRepository.deleteDraftLimits(projectId, draft.id());
        for (LimitRequest limit : requested) {
            limits.requireGuestPlan(
                    workspaceId, limit.monthlyQuota(), limit.rateLimitRequests(), limit.rateWindowSeconds());
            planRepository.insertLimit(projectId, draft.id(), requireActiveMeter(projectId, limit.meterKey()).id(),
                    limit.monthlyQuota(), limit.rateLimitRequests(), limit.rateWindowSeconds());
        }
        auditLog.record(workspaceId, projectId, scope.actorId(), "PLAN_LIMITS_REPLACED", draft.id(),
                planName(projectId, planId) + " v" + version + ", meters: " + requested.size());
        return details(projectId, planId);
    }

    @Transactional
    public PlanDetails publish(
            OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID planId, int version
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        requireActivePlan(projectId, planId);
        VersionRow draft = requireDraft(projectId, planId, version);
        List<LimitRow> rows = planRepository.findLimits(projectId, draft.id());
        if (rows.isEmpty()) {
            throw ApiException.conflict(ErrorCodes.PLAN_HAS_NO_LIMITS, "Add at least one meter before publishing");
        }
        requireMetersActive(rows);
        if (!planRepository.publish(projectId, draft.id(), clock.instant())) {
            throw versionPublished();
        }
        auditLog.record(workspaceId, projectId, scope.actorId(), "PLAN_PUBLISHED", draft.id(),
                planName(projectId, planId) + " v" + version);
        return details(projectId, planId);
    }

    /** For assigning customers: the version must be published, and its plan and meters still in use. */
    public void requireAssignable(UUID projectId, UUID versionId) {
        VersionRow version = planRepository.findVersion(projectId, versionId)
                .orElseThrow(() -> ApiException.notFound("Plan version was not found"));
        if (version.draft()) {
            throw ApiException.conflict(
                    ErrorCodes.VERSION_NOT_PUBLISHED, "Publish this version before assigning it");
        }
        requireActivePlan(projectId, version.planId());
        requireMetersActive(planRepository.findLimits(projectId, versionId));
    }

    private void copyLimits(UUID projectId, UUID fromVersionId, UUID toVersionId) {
        planRepository.findLimits(projectId, fromVersionId).stream()
                .filter(LimitRow::meterActive)
                .forEach(row -> planRepository.insertLimit(projectId, toVersionId, row.meterId(),
                        row.monthlyQuota(), row.rateLimitRequests(), row.rateWindowSeconds()));
    }

    private PlanDetails details(UUID projectId, UUID planId) {
        PlanSummary plan = requirePlan(projectId, planId);
        List<VersionView> versions = planRepository.findVersions(projectId, planId).stream()
                .map(row -> new VersionView(row.id(), row.version(), row.status(), row.createdAt(),
                        row.publishedAt(), planRepository.findLimits(projectId, row.id())))
                .toList();
        return new PlanDetails(plan, versions);
    }

    private PlanSummary requirePlan(UUID projectId, UUID planId) {
        return planRepository.findPlan(projectId, planId)
                .orElseThrow(() -> ApiException.notFound("Plan was not found"));
    }

    private void requireActivePlan(UUID projectId, UUID planId) {
        if (!requirePlan(projectId, planId).active()) {
            throw ApiException.conflict(ErrorCodes.PLAN_ARCHIVED, "This plan is archived");
        }
    }

    private String planName(UUID projectId, UUID planId) {
        return requirePlan(projectId, planId).name();
    }

    private VersionRow requireDraft(UUID projectId, UUID planId, int version) {
        VersionRow row = requireVersion(planRepository.findVersions(projectId, planId), version);
        if (!row.draft()) {
            throw versionPublished();
        }
        return row;
    }

    private static VersionRow requireVersion(List<VersionRow> versions, int version) {
        return versions.stream()
                .filter(row -> row.version() == version)
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Plan version was not found"));
    }

    private MeterView requireActiveMeter(UUID projectId, String key) {
        MeterView meter = meterRepository.findByKey(projectId, key)
                .orElseThrow(() -> ApiException.invalid("This project has no meter called " + key));
        if (!meter.active()) {
            throw meterArchived(key);
        }
        return meter;
    }

    private static void requireMetersActive(List<LimitRow> rows) {
        rows.stream().filter(row -> !row.meterActive()).findFirst().ifPresent(row -> {
            throw meterArchived(row.meterKey());
        });
    }

    private static ApiException meterArchived(String key) {
        return ApiException.conflict(ErrorCodes.METER_ARCHIVED, "The meter " + key + " is archived");
    }

    private static ApiException versionPublished() {
        return ApiException.conflict(
                ErrorCodes.VERSION_PUBLISHED,
                "A published version cannot be changed; create a new draft instead"
        );
    }

    public record PlanDetails(PlanSummary plan, List<VersionView> versions) {
    }

    public record VersionView(
            UUID id, int version, String status, Instant createdAt, Instant publishedAt, List<LimitRow> limits
    ) {
    }
}

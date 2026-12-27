package com.meterlatch.customers;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.audit.AuditLog;
import com.meterlatch.catalog.PlanCatalogService;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.customers.AssignmentRepository.AssignmentRow;
import com.meterlatch.customers.CustomerRepository.CustomerView;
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

@Service
public class CustomerService {

    private final com.meterlatch.guest.WorkspaceLimits limits;
    private final CustomerRepository customerRepository;
    private final AssignmentRepository assignmentRepository;
    private final PlanCatalogService planService;
    private final WorkspaceAccess access;
    private final AuditLog auditLog;
    private final Clock clock;

    public CustomerService(
            com.meterlatch.guest.WorkspaceLimits limits,
            CustomerRepository customerRepository,
            AssignmentRepository assignmentRepository,
            PlanCatalogService planService,
            WorkspaceAccess access,
            AuditLog auditLog,
            Clock clock
    ) {
        this.limits = limits;
        this.customerRepository = customerRepository;
        this.assignmentRepository = assignmentRepository;
        this.planService = planService;
        this.access = access;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    public PageResponse<CustomerView> list(
            OperatorPrincipal operator, UUID workspaceId, UUID projectId, String search, Paging paging
    ) {
        access.forReading(operator, workspaceId, projectId);
        String term = search.trim();
        return new PageResponse<>(
                customerRepository.list(projectId, term, currentPeriod().start(), paging),
                paging.page(),
                paging.size(),
                customerRepository.count(projectId, term)
        );
    }

    public CustomerView get(OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID customerId) {
        return require(access.forReading(operator, workspaceId, projectId), customerId);
    }

    @Transactional
    public CustomerView create(
            OperatorPrincipal operator, UUID workspaceId, UUID projectId, String externalId, String displayName
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        if (customerRepository.count(projectId) >= limits.maxCustomers(workspaceId)) {
            throw ApiException.conflict(
                    ErrorCodes.LIMIT_REACHED,
                    "A project can have at most " + limits.maxCustomers(workspaceId) + " customers"
            );
        }
        UUID id = UUID.randomUUID();
        if (!customerRepository.insert(id, projectId, externalId, blankToNull(displayName), clock.instant())) {
            throw ApiException.conflict(ErrorCodes.ALREADY_EXISTS, "A customer with this ID already exists");
        }
        auditLog.record(workspaceId, projectId, scope.actorId(), "CUSTOMER_CREATED", id, externalId);
        return require(scope, id);
    }

    @Transactional
    public CustomerView update(
            OperatorPrincipal operator,
            UUID workspaceId,
            UUID projectId,
            UUID customerId,
            String displayName,
            Boolean disabled
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        CustomerView current = require(scope, customerId);
        String nextStatus = disabled == null ? current.status() : (disabled ? "DISABLED" : "ACTIVE");
        customerRepository.update(
                projectId,
                customerId,
                displayName == null ? current.displayName() : blankToNull(displayName),
                nextStatus
        );
        auditLog.record(workspaceId, projectId, scope.actorId(), "CUSTOMER_UPDATED", customerId,
                current.externalId() + ", " + nextStatus);
        return require(scope, customerId);
    }

    public List<AssignmentView> assignments(
            OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID customerId
    ) {
        require(access.forReading(operator, workspaceId, projectId), customerId);
        return views(projectId, customerId);
    }

    /**
     * A customer's plan never changes in the middle of a month. CURRENT is only for a customer who has
     * no plan yet; everyone else is moved from the start of next month, and can be moved again until then.
     */
    @Transactional
    public List<AssignmentView> assign(
            OperatorPrincipal operator,
            UUID workspaceId,
            UUID projectId,
            UUID customerId,
            UUID planVersionId,
            EffectiveFrom effective
    ) {
        ProjectScope scope = access.forChange(operator, workspaceId, projectId);
        // Before reading the clock: usage must not start a new month on the old plan meanwhile.
        customerRepository.lock(projectId, customerId);
        CustomerView customer = require(scope, customerId);
        if (!customer.active()) {
            throw ApiException.conflict(ErrorCodes.CUSTOMER_DISABLED, "This customer is disabled");
        }
        planService.requireAssignable(projectId, planVersionId);

        Instant now = clock.instant();
        BillingPeriod period = BillingPeriod.containing(now);
        Instant start = effective == EffectiveFrom.CURRENT ? period.start() : period.end();
        if (effective == EffectiveFrom.CURRENT) {
            requireNoActivePlan(projectId, customerId, period);
        } else {
            assignmentRepository.deleteScheduled(projectId, customerId, start);
        }
        assignmentRepository.insert(UUID.randomUUID(), projectId, customerId, planVersionId, start, now);
        List<AssignmentView> assignments = views(projectId, customerId);
        String plan = assignments.stream()
                .filter(row -> row.effectivePeriodStart().equals(start))
                .findFirst()
                .map(row -> row.planName() + " v" + row.version())
                .orElseThrow();
        auditLog.record(workspaceId, projectId, scope.actorId(), "PLAN_ASSIGNED", customerId,
                customer.externalId() + ": " + plan + " from " + start.toString().substring(0, 10));
        return assignments;
    }

    private void requireNoActivePlan(UUID projectId, UUID customerId, BillingPeriod period) {
        boolean hasPlan = assignmentRepository.find(projectId, customerId).stream()
                .anyMatch(row -> !row.effectivePeriodStart().isAfter(period.start()));
        if (hasPlan) {
            throw ApiException.conflict(
                    ErrorCodes.PLAN_ALREADY_ACTIVE,
                    "This customer already has a plan this month; schedule the change for next month"
            );
        }
    }

    private List<AssignmentView> views(UUID projectId, UUID customerId) {
        Instant periodStart = currentPeriod().start();
        List<AssignmentRow> rows = assignmentRepository.find(projectId, customerId);
        UUID activeId = rows.stream()
                .filter(row -> !row.effectivePeriodStart().isAfter(periodStart))
                .findFirst()
                .map(AssignmentRow::id)
                .orElse(null);
        return rows.stream()
                .map(row -> new AssignmentView(row.id(), row.planId(), row.planVersionId(), row.planName(),
                        row.version(), row.effectivePeriodStart(), row.assignedAt(), state(row, activeId, periodStart)))
                .toList();
    }

    private static AssignmentState state(AssignmentRow row, UUID activeId, Instant periodStart) {
        if (row.effectivePeriodStart().isAfter(periodStart)) {
            return AssignmentState.SCHEDULED;
        }
        return row.id().equals(activeId) ? AssignmentState.ACTIVE : AssignmentState.PAST;
    }

    private CustomerView require(ProjectScope scope, UUID customerId) {
        return customerRepository.find(scope.projectId(), customerId, currentPeriod().start())
                .orElseThrow(() -> ApiException.notFound("Customer was not found"));
    }

    private BillingPeriod currentPeriod() {
        return BillingPeriod.containing(clock.instant());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public enum EffectiveFrom { CURRENT, NEXT }

    public enum AssignmentState { ACTIVE, SCHEDULED, PAST }

    public record AssignmentView(
            UUID id,
            UUID planId,
            UUID planVersionId,
            String planName,
            int version,
            Instant effectivePeriodStart,
            Instant assignedAt,
            AssignmentState state
    ) {
    }
}

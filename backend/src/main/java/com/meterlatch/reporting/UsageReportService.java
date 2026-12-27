package com.meterlatch.reporting;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.admission.PeriodParser;
import com.meterlatch.catalog.MeterRepository;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.customers.CustomerRepository;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.reporting.UsageReportRepository.CustomerUsage;
import com.meterlatch.reporting.UsageReportRepository.DecisionFilter;
import com.meterlatch.reporting.UsageReportRepository.DecisionStatus;
import com.meterlatch.reporting.UsageReportRepository.DecisionView;
import com.meterlatch.reporting.UsageReportRepository.MeterUsage;
import com.meterlatch.reporting.UsageReportRepository.RequestCounts;
import com.meterlatch.reporting.UsageReportRepository.Totals;
import com.meterlatch.workspace.WorkspaceAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Usage of one meter at a time, because units of different meters cannot be added together. */
@Service
public class UsageReportService {

    private static final int DEFAULT_DAYS = 30;
    private static final int MAX_DAYS = 92;

    private final UsageReportRepository repository;
    private final MeterRepository meterRepository;
    private final CustomerRepository customerRepository;
    private final WorkspaceAccess access;
    private final Clock clock;

    public UsageReportService(
            UsageReportRepository repository,
            MeterRepository meterRepository,
            CustomerRepository customerRepository,
            WorkspaceAccess access,
            Clock clock
    ) {
        this.repository = repository;
        this.meterRepository = meterRepository;
        this.customerRepository = customerRepository;
        this.access = access;
        this.clock = clock;
    }

    /** All numbers come from one database snapshot, so they agree with each other. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UsageSummary summary(
            OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID meterId, String month, Paging paging
    ) {
        access.forReading(operator, workspaceId, projectId);
        requireMeter(projectId, meterId);
        BillingPeriod period = PeriodParser.resolve(month, clock);
        Totals totals = repository.totals(projectId, meterId, period.start());
        RequestCounts requests = repository.requestCounts(projectId, meterId, period.start());
        return new UsageSummary(
                period.yearMonth(),
                period.end(),
                totals.usedUnits(),
                totals.projectedUnits(),
                requests.pendingUnits(),
                requests.accepted(),
                requests.refused(),
                totals.lastProcessedAt(),
                new PageResponse<>(
                        repository.customers(projectId, meterId, period.start(), paging),
                        paging.page(),
                        paging.size(),
                        totals.customers()
                )
        );
    }

    public DailyUsage daily(
            OperatorPrincipal operator, UUID workspaceId, UUID projectId,
            UUID meterId, UUID customerId, LocalDate from, LocalDate to
    ) {
        access.forReading(operator, workspaceId, projectId);
        requireMeter(projectId, meterId);
        LocalDate last = to == null ? LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC) : to;
        LocalDate first = from == null ? last.minusDays(DEFAULT_DAYS - 1) : from;
        long days = ChronoUnit.DAYS.between(first, last) + 1;
        if (days < 1 || days > MAX_DAYS) {
            throw ApiException.invalid("from and to must cover 1 to " + MAX_DAYS + " days");
        }
        Map<LocalDate, Long> used = repository.daily(projectId, meterId, customerId, first, last);
        return new DailyUsage(first.datesUntil(last.plusDays(1))
                .map(day -> new DayUsage(day, used.getOrDefault(day, 0L)))
                .toList());
    }

    public PageResponse<DecisionView> decisions(
            OperatorPrincipal operator, UUID workspaceId, UUID projectId,
            String month, UUID meterId, UUID customerId, DecisionStatus status, Paging paging
    ) {
        access.forReading(operator, workspaceId, projectId);
        DecisionFilter filter = new DecisionFilter(
                PeriodParser.resolve(month, clock).start(), meterId, customerId, status);
        return new PageResponse<>(
                repository.decisions(projectId, filter, paging),
                paging.page(),
                paging.size(),
                repository.countDecisions(projectId, filter)
        );
    }

    public CustomerAllowance customer(
            OperatorPrincipal operator, UUID workspaceId, UUID projectId, UUID customerId, String month
    ) {
        access.forReading(operator, workspaceId, projectId);
        BillingPeriod period = PeriodParser.resolve(month, clock);
        customerRepository.find(projectId, customerId, period.start())
                .orElseThrow(() -> ApiException.notFound("Customer was not found"));
        return new CustomerAllowance(
                period.yearMonth(), period.end(), repository.meters(projectId, customerId, period.start()));
    }

    private void requireMeter(UUID projectId, UUID meterId) {
        meterRepository.find(projectId, meterId).orElseThrow(() -> ApiException.notFound("Meter was not found"));
    }

    public record UsageSummary(
            String period,
            Instant resetsAt,
            long usedUnits,
            long projectedUnits,
            long pendingUnits,
            long acceptedRequests,
            long refusedRequests,
            Instant lastProcessedAt,
            PageResponse<CustomerUsage> customers
    ) {
    }

    public record DailyUsage(List<DayUsage> days) {
    }

    public record DayUsage(LocalDate day, long units) {
    }

    public record CustomerAllowance(String period, Instant resetsAt, List<MeterUsage> meters) {
    }
}

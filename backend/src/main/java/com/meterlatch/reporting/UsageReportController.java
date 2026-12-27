package com.meterlatch.reporting;

import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.reporting.UsageReportRepository.DecisionStatus;
import com.meterlatch.reporting.UsageReportRepository.DecisionView;
import com.meterlatch.reporting.UsageReportService.CustomerAllowance;
import com.meterlatch.reporting.UsageReportService.DailyUsage;
import com.meterlatch.reporting.UsageReportService.UsageSummary;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/** Usage reports for signed-in people. {@code period} is a UTC month such as 2026-12; the default is this month. */
@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/projects/{projectId}")
public class UsageReportController {

    private final UsageReportService reportService;

    public UsageReportController(UsageReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/usage/summary")
    public UsageSummary summary(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam UUID meterId,
            @RequestParam(required = false) String period,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return reportService.summary(operator, workspaceId, projectId, meterId, period, new Paging(page, size));
    }

    @GetMapping("/usage/daily")
    public DailyUsage daily(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam UUID meterId,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to
    ) {
        return reportService.daily(operator, workspaceId, projectId, meterId, customerId, from, to);
    }

    @GetMapping("/usage/decisions")
    public PageResponse<DecisionView> decisions(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(required = false) String period,
            @RequestParam(required = false) UUID meterId,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) DecisionStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return reportService.decisions(
                operator, workspaceId, projectId, period, meterId, customerId, status, new Paging(page, size));
    }

    @GetMapping("/customers/{customerId}/usage")
    public CustomerAllowance customer(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID customerId,
            @RequestParam(required = false) String period
    ) {
        return reportService.customer(operator, workspaceId, projectId, customerId, period);
    }
}

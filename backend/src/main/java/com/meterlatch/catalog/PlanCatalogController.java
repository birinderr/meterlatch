package com.meterlatch.catalog;

import com.meterlatch.catalog.PlanCatalogRepository.PlanSummary;
import com.meterlatch.catalog.PlanCatalogService.PlanDetails;
import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.OperatorPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/projects/{projectId}/plans")
public class PlanCatalogController {

    private final PlanCatalogService planService;

    public PlanCatalogController(PlanCatalogService planService) {
        this.planService = planService;
    }

    @GetMapping
    public PageResponse<PlanSummary> list(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return planService.list(operator, workspaceId, projectId, new Paging(page, size));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PlanDetails create(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody PlanRequest request
    ) {
        return planService.create(operator, workspaceId, projectId, request.key(), request.name());
    }

    @GetMapping("/{planId}")
    public PlanDetails get(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID planId
    ) {
        return planService.get(operator, workspaceId, projectId, planId);
    }

    @PatchMapping("/{planId}")
    public PlanDetails update(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID planId,
            @Valid @RequestBody PlanUpdate request
    ) {
        return planService.update(operator, workspaceId, projectId, planId, request.name(), request.archived());
    }

    @PostMapping("/{planId}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    public PlanDetails createDraft(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID planId,
            @Valid @RequestBody DraftRequest request
    ) {
        return planService.createDraft(operator, workspaceId, projectId, planId, request.cloneFromVersion());
    }

    @PutMapping("/{planId}/versions/{version}/limits")
    public PlanDetails replaceLimits(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID planId,
            @PathVariable int version,
            @Valid @RequestBody LimitsRequest request
    ) {
        return planService.replaceLimits(operator, workspaceId, projectId, planId, version, request.limits());
    }

    @PostMapping("/{planId}/versions/{version}/publish")
    public PlanDetails publish(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID planId,
            @PathVariable int version
    ) {
        return planService.publish(operator, workspaceId, projectId, planId, version);
    }

    public record PlanRequest(
            @NotNull
            @Pattern(regexp = MeterController.KEY_PATTERN, message = MeterController.KEY_MESSAGE)
            String key,
            @NotBlank @Size(max = 80) String name
    ) {
    }

    /** Omitted fields stay as they are. */
    public record PlanUpdate(
            @Size(max = 80)
            @Pattern(regexp = MeterController.NOT_BLANK_PATTERN, message = "must not be blank")
            String name,
            Boolean archived
    ) {
    }

    public record DraftRequest(@Min(1) Integer cloneFromVersion) {
    }

    public record LimitsRequest(@NotNull @Size(max = 50) List<@NotNull @Valid LimitRequest> limits) {
    }

    public record LimitRequest(
            @NotNull
            @Pattern(regexp = MeterController.KEY_PATTERN, message = MeterController.KEY_MESSAGE)
            String meterKey,
            @NotNull @Min(1) @Max(1_000_000_000) Long monthlyQuota,
            @NotNull @Min(1) @Max(100_000) Integer rateLimitRequests,
            @NotNull @Min(1) @Max(3600) Integer rateWindowSeconds
    ) {
    }
}

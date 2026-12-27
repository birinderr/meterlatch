package com.meterlatch.reconciliation;

import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.reconciliation.ProjectReconciliationService.Replay;
import com.meterlatch.reconciliation.ProjectReconciliationService.Report;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/projects/{projectId}/reconciliation")
public class ProjectReconciliationController {

    private final ProjectReconciliationService reconciliationService;

    public ProjectReconciliationController(ProjectReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    @GetMapping
    public Report check(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam UUID meterId,
            @RequestParam(required = false) String period
    ) {
        return reconciliationService.check(operator, workspaceId, projectId, meterId, period);
    }

    @PostMapping("/{eventId}/replay")
    public Replay replay(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID eventId
    ) {
        return reconciliationService.replay(operator, workspaceId, projectId, eventId);
    }
}

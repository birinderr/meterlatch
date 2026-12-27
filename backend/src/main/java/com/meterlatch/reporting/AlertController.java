package com.meterlatch.reporting;

import com.meterlatch.common.ApiException;
import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.reporting.AlertRepository.AlertView;
import com.meterlatch.workspace.WorkspaceAccess;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.UUID;

/** Alerts at 80% and 100% of a quota. They follow the Kafka totals, so they can arrive after the limit applies. */
@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/projects/{projectId}/alerts")
public class AlertController {

    private final AlertRepository alertRepository;
    private final WorkspaceAccess access;
    private final Clock clock;

    public AlertController(AlertRepository alertRepository, WorkspaceAccess access, Clock clock) {
        this.alertRepository = alertRepository;
        this.access = access;
        this.clock = clock;
    }

    @GetMapping
    public PageResponse<AlertView> list(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(defaultValue = "false") boolean unread,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Paging paging = new Paging(page, size);
        access.forReading(operator, workspaceId, projectId);
        return new PageResponse<>(
                alertRepository.list(projectId, unread, paging),
                paging.page(),
                paging.size(),
                alertRepository.count(projectId, unread)
        );
    }

    @PostMapping("/{alertId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID alertId
    ) {
        access.requireOwner(operator, workspaceId);
        access.forReading(operator, workspaceId, projectId);
        if (!alertRepository.markRead(projectId, alertId, clock.instant())) {
            throw ApiException.notFound("Alert was not found");
        }
    }
}

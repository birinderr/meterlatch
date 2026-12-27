package com.meterlatch.guest;

import com.meterlatch.identity.OperatorPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/projects/{projectId}/playground")
@GuestEnabled
public class PlaygroundController {

    private final PlaygroundService playground;

    public PlaygroundController(PlaygroundService playground) {
        this.playground = playground;
    }

    @PostMapping("/runs")
    public PlaygroundService.RunResult run(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestBody PlaygroundService.RunRequest request
    ) {
        return playground.run(operator, workspaceId, projectId, request);
    }

    @GetMapping("/attempts")
    public List<PlaygroundService.AttemptView> attempts(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId
    ) {
        return playground.recent(operator, workspaceId, projectId);
    }

    @PostMapping("/events/{eventId}/release")
    public PlaygroundService.ReleaseResult release(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID eventId
    ) {
        return playground.release(operator, workspaceId, projectId, eventId);
    }
}

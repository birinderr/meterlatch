package com.meterlatch.demo;

import com.meterlatch.admission.auth.TenantPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/demo")
@DemoEnabled
public class DemoController {

    private final DemoSessionService sessionService;
    private final DemoRunService runService;

    public DemoController(DemoSessionService sessionService, DemoRunService runService) {
        this.sessionService = sessionService;
        this.runService = runService;
    }

    @PostMapping("/sessions")
    public ResponseEntity<DemoSessionService.DemoSession> createSession(@Valid @RequestBody SessionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(sessionService.create(request.scenario()));
    }

    @PostMapping("/runs")
    public DemoRunService.RunResult run(Authentication authentication, @RequestBody RunRequest request) {
        return runService.run(principal(authentication), request.requests(), request.units());
    }

    @PostMapping("/events/{eventId}/release")
    public DemoRunService.ReleaseResult release(Authentication authentication, @PathVariable UUID eventId) {
        return runService.release(principal(authentication), eventId);
    }

    private static TenantPrincipal principal(Authentication authentication) {
        return (TenantPrincipal) authentication.getPrincipal();
    }

    public record SessionRequest(@NotNull DemoScenario scenario) {
    }

    public record RunRequest(Integer requests, Integer units) {
    }
}

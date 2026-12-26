package com.meterlatch.reconciliation;

import com.meterlatch.admission.auth.TenantPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reconciliation")
public class ReconciliationController {

    private final ReconciliationService reconciliationService;

    public ReconciliationController(ReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    @GetMapping
    public ReconciliationService.ReconciliationSnapshot snapshot(
            Authentication authentication,
            @RequestParam(name = "period", required = false) String period
    ) {
        return reconciliationService.snapshot(principal(authentication), period);
    }

    @PostMapping("/{eventId}/replay")
    public ResponseEntity<ReconciliationService.ReplayResult> replay(
            Authentication authentication,
            @PathVariable UUID eventId
    ) {
        ReconciliationService.ReplayResult result = reconciliationService.replay(principal(authentication), eventId);
        HttpStatus status = "ENQUEUED".equals(result.status()) ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return new ResponseEntity<>(result, status);
    }

    private static TenantPrincipal principal(Authentication authentication) {
        return (TenantPrincipal) authentication.getPrincipal();
    }
}

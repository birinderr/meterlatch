package com.meterlatch.enforcement;

import com.meterlatch.common.RequestIdFilter;
import com.meterlatch.integration.IntegrationPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Called by a developer's backend with a project key. */
@RestController
@RequestMapping("/api/v2/usage")
public class ProjectUsageController {

    private final ProjectAdmissionService admissionService;
    private final AllowanceService allowanceService;

    public ProjectUsageController(ProjectAdmissionService admissionService, AllowanceService allowanceService) {
        this.admissionService = admissionService;
        this.allowanceService = allowanceService;
    }

    @PostMapping("/admit")
    public ResponseEntity<Object> admit(
            @AuthenticationPrincipal IntegrationPrincipal caller,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ProjectAdmitRequest request,
            HttpServletRequest httpRequest
    ) {
        String requestId = String.valueOf(httpRequest.getAttribute(RequestIdFilter.ATTR));
        return admissionService.admit(caller, idempotencyKey, request, requestId).toResponse();
    }

    /** For showing a customer what is left. Only {@code admit} may be used to allow work. */
    @GetMapping("/customers/{customerId}/meters/{meterKey}")
    public AllowanceService.Allowance allowance(
            @AuthenticationPrincipal IntegrationPrincipal caller,
            @PathVariable String customerId,
            @PathVariable String meterKey
    ) {
        return allowanceService.get(caller, customerId, meterKey);
    }
}

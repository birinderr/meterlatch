package com.meterlatch.admission;

import com.meterlatch.admission.auth.TenantPrincipal;
import com.meterlatch.common.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/usage")
public class AdmissionController {

    private final AdmissionService admissionService;

    public AdmissionController(AdmissionService admissionService) {
        this.admissionService = admissionService;
    }

    @PostMapping("/admit")
    public ResponseEntity<Object> admit(
            Authentication authentication,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody AdmitRequest request,
            HttpServletRequest httpRequest
    ) {
        TenantPrincipal tenant = (TenantPrincipal) authentication.getPrincipal();
        String requestId = String.valueOf(httpRequest.getAttribute(RequestIdFilter.ATTR));
        AdmissionResult result = admissionService.admit(tenant, idempotencyKey, request, requestId);

        HttpHeaders headers = new HttpHeaders();
        if (result.replayed()) {
            headers.add("Idempotency-Replayed", "true");
        }
        if (result.retryAfterSeconds() != null) {
            headers.add(HttpHeaders.RETRY_AFTER, String.valueOf(result.retryAfterSeconds()));
        }
        return new ResponseEntity<>(result.body(), headers, result.status());
    }
}

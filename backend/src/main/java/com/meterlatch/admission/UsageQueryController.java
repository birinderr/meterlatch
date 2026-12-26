package com.meterlatch.admission;

import com.meterlatch.admission.auth.TenantPrincipal;
import com.meterlatch.common.PageResponse;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/usage")
public class UsageQueryController {

    private final UsageQueryService usageQueryService;

    public UsageQueryController(UsageQueryService usageQueryService) {
        this.usageQueryService = usageQueryService;
    }

    @GetMapping("/summary")
    public UsageQueryService.UsageSummary summary(
            Authentication authentication,
            @RequestParam(name = "period", required = false) String period
    ) {
        return usageQueryService.summary(principal(authentication), period);
    }

    @GetMapping("/decisions")
    public PageResponse<UsageQueryService.DecisionItem> decisions(
            Authentication authentication,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size
    ) {
        return usageQueryService.decisions(principal(authentication), page, size);
    }

    @GetMapping("/events")
    public PageResponse<UsageQueryService.EventItem> events(
            Authentication authentication,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size
    ) {
        return usageQueryService.events(principal(authentication), page, size);
    }

    private static TenantPrincipal principal(Authentication authentication) {
        return (TenantPrincipal) authentication.getPrincipal();
    }
}

package com.meterlatch.customers;

import com.meterlatch.common.ApiException;
import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.customers.CustomerRepository.CustomerView;
import com.meterlatch.customers.CustomerService.AssignmentView;
import com.meterlatch.customers.CustomerService.EffectiveFrom;
import com.meterlatch.identity.OperatorPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/projects/{projectId}/customers")
public class CustomerController {

    private static final int MAX_SEARCH_LENGTH = 128;

    private final CustomerService customerService;

    public CustomerController(CustomerService customerService) {
        this.customerService = customerService;
    }

    @GetMapping
    public PageResponse<CustomerView> list(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        if (search.length() > MAX_SEARCH_LENGTH) {
            throw ApiException.invalid("search must be at most " + MAX_SEARCH_LENGTH + " characters");
        }
        return customerService.list(operator, workspaceId, projectId, search, new Paging(page, size));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CustomerView create(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody CustomerRequest request
    ) {
        return customerService.create(operator, workspaceId, projectId, request.externalId(), request.displayName());
    }

    @GetMapping("/{customerId}")
    public CustomerView get(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID customerId
    ) {
        return customerService.get(operator, workspaceId, projectId, customerId);
    }

    @PatchMapping("/{customerId}")
    public CustomerView update(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID customerId,
            @Valid @RequestBody CustomerUpdate request
    ) {
        return customerService.update(
                operator, workspaceId, projectId, customerId, request.displayName(), request.disabled());
    }

    @GetMapping("/{customerId}/assignments")
    public List<AssignmentView> assignments(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID customerId
    ) {
        return customerService.assignments(operator, workspaceId, projectId, customerId);
    }

    @PostMapping("/{customerId}/assignments")
    @ResponseStatus(HttpStatus.CREATED)
    public List<AssignmentView> assign(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID customerId,
            @Valid @RequestBody AssignmentRequest request
    ) {
        return customerService.assign(
                operator, workspaceId, projectId, customerId, request.planVersionId(), request.effective());
    }

    public record CustomerRequest(
            @NotNull @Pattern(
                    regexp = "[A-Za-z0-9][A-Za-z0-9._:@-]{0,127}",
                    message = "must be 1 to 128 letters, digits or . _ : @ - and start with a letter or digit"
            ) String externalId,
            @Size(max = 80) String displayName
    ) {
    }

    /** The external ID is permanent. Omitted fields stay as they are; an empty name clears it. */
    public record CustomerUpdate(@Size(max = 80) String displayName, Boolean disabled) {
    }

    public record AssignmentRequest(@NotNull UUID planVersionId, @NotNull EffectiveFrom effective) {
    }
}

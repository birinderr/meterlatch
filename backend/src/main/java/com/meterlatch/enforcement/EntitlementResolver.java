package com.meterlatch.enforcement;

import com.meterlatch.admission.BillingPeriod;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.enforcement.EntitlementRepository.CustomerRow;
import com.meterlatch.enforcement.EntitlementRepository.MeterLimit;
import com.meterlatch.integration.IntegrationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Turns "this customer, this meter" into a limit, or into the error that says what is missing. */
@Component
public class EntitlementResolver {

    private final EntitlementRepository repository;

    public EntitlementResolver(EntitlementRepository repository) {
        this.repository = repository;
    }

    public UUID requireCustomer(IntegrationPrincipal caller, String externalId) {
        if (!caller.projectActive()) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCodes.PROJECT_ARCHIVED, "This project is archived");
        }
        CustomerRow customer = repository.findCustomer(caller.projectId(), externalId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        ErrorCodes.CUSTOMER_NOT_FOUND,
                        "This project has no customer with that ID"
                ));
        if (!customer.active()) {
            throw customerDisabled();
        }
        return customer.id();
    }

    public UUID requireMeter(UUID projectId, String meterKey) {
        return repository.findMeterId(projectId, meterKey)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        ErrorCodes.METER_NOT_FOUND,
                        "This project has no meter with that key"
                ));
    }

    public MeterLimit requireLimit(UsageTarget target, BillingPeriod period) {
        MeterLimit limit = repository
                .findPlan(target.projectId(), target.customerId(), target.meterId(), period.start())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.FORBIDDEN,
                        ErrorCodes.NO_ACTIVE_PLAN,
                        "This customer has no plan for the current month"
                ))
                .limit();
        if (limit == null) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    ErrorCodes.METER_NOT_ENTITLED,
                    "This customer's plan does not include that meter"
            );
        }
        return limit;
    }

    /** Call inside a transaction, before {@link #requireLimit}. */
    public void lockCustomer(UsageTarget target) {
        if (!repository.lockActiveCustomer(target.projectId(), target.customerId())) {
            throw customerDisabled();
        }
    }

    private static ApiException customerDisabled() {
        return new ApiException(HttpStatus.FORBIDDEN, ErrorCodes.CUSTOMER_DISABLED, "This customer is disabled");
    }

    /** Whose usage of what. The three IDs always travel together, so none can be left out of a query. */
    public record UsageTarget(UUID projectId, UUID customerId, UUID meterId) {
    }
}

package com.smartbusiness.platform.contract.application;

import java.util.Objects;

/** Refuses a contract deactivation while durable budget or allocation references still exist. */
public final class ContractReferencedException extends RuntimeException {

    private final ContractReferenceCounts impactSummary;

    public ContractReferencedException(ContractReferenceCounts impactSummary) {
        super("CONTRACT_REFERENCED");
        this.impactSummary = Objects.requireNonNull(impactSummary, "impactSummary must not be null");
    }

    public ContractReferenceCounts impactSummary() {
        return impactSummary;
    }
}

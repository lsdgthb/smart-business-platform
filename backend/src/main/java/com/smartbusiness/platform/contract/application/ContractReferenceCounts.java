package com.smartbusiness.platform.contract.application;

/** Safe contract deactivation impact summary backed by budget, allocation and incident association tables. */
public record ContractReferenceCounts(int budgetProjects, int paymentAllocations, int incidents) {

    public static ContractReferenceCounts none() {
        return new ContractReferenceCounts(0, 0, 0);
    }
}

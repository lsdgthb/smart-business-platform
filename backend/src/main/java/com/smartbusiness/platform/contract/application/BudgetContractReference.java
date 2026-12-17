package com.smartbusiness.platform.contract.application;

import java.util.Objects;
import java.util.UUID;

/** Immutable identity facts returned after an authorized budget contract lock is acquired. */
public record BudgetContractReference(int contractFiscalYear, UUID contractId) {

    public BudgetContractReference {
        Objects.requireNonNull(contractId, "contractId must not be null");
    }
}

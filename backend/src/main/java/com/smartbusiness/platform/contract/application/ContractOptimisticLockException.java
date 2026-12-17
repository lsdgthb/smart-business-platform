package com.smartbusiness.platform.contract.application;

import java.util.Objects;

import org.springframework.dao.OptimisticLockingFailureException;

/** Carries the authorized, current contract aggregate for a stale contract-sheet write response. */
public final class ContractOptimisticLockException extends OptimisticLockingFailureException {

    private final ContractSheetItem currentSnapshot;

    public ContractOptimisticLockException(ContractSheetItem currentSnapshot) {
        super("Contract aggregate version does not match the persisted version");
        this.currentSnapshot = Objects.requireNonNull(currentSnapshot, "currentSnapshot must not be null");
    }

    public ContractSheetItem currentSnapshot() {
        return currentSnapshot;
    }
}

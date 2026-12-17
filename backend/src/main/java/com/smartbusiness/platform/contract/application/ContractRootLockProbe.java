package com.smartbusiness.platform.contract.application;

import java.util.UUID;

/** Observes contract root-lock phases; production implementations must never block a write. */
public interface ContractRootLockProbe {

    void beforeRootLockAttempt(UUID contractId);

    void afterRootLockAcquired(UUID contractId);
}

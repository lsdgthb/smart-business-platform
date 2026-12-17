package com.smartbusiness.platform.contract.application;

import java.util.UUID;

import org.springframework.stereotype.Component;

/** Production lock probe deliberately has no synchronization behavior. */
@Component
public class NoopContractRootLockProbe implements ContractRootLockProbe {

    @Override
    public void beforeRootLockAttempt(UUID contractId) {
    }

    @Override
    public void afterRootLockAcquired(UUID contractId) {
    }
}

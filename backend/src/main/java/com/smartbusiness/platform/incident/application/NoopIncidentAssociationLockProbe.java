package com.smartbusiness.platform.incident.application;

import java.util.UUID;

import org.springframework.stereotype.Component;

/** Production association-lock probe deliberately has no synchronization behavior. */
@Component
public class NoopIncidentAssociationLockProbe implements IncidentAssociationLockProbe {

    @Override
    public void afterContractLockAcquired(UUID contractId) {
    }

    @Override
    public void afterBudgetProjectLockAcquired(UUID budgetProjectId) {
    }
}

package com.smartbusiness.platform.incident.application;

import java.util.UUID;

/** Observes association row-lock acquisition; production implementations must never block a write. */
public interface IncidentAssociationLockProbe {

    void afterContractLockAcquired(UUID contractId);

    void afterBudgetProjectLockAcquired(UUID budgetProjectId);
}

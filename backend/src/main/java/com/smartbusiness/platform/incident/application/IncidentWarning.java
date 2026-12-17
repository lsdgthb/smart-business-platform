package com.smartbusiness.platform.incident.application;

import java.util.UUID;

/** Authorized, read-only result of the single approved automatic incident warning rule. */
public record IncidentWarning(
        String code,
        UUID budgetProjectId,
        String projectName,
        String annualExpectedExpenditureCents,
        String quarterPlanTotalCents,
        String differenceCents) { }

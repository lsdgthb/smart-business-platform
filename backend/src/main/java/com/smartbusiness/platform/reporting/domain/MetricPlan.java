package com.smartbusiness.platform.reporting.domain;

/** Fixed source plans. Each value maps to SQL authored and owned by the server. */
public enum MetricPlan {
    BUDGET_ANNUAL_EXPECTED,
    BUDGET_QUARTER_PLANNED,
    CONTRACT_TOTAL,
    CONTRACT_PAYABLE,
    CONTRACT_ACCRUAL,
    CONTRACT_PAID,
    BUDGET_PROJECT_PAID,
    CONTRACT_EXPOSURE,
    INCIDENT_ESTIMATED_IMPACT
}

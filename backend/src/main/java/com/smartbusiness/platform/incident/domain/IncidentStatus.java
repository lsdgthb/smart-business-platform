package com.smartbusiness.platform.incident.domain;

import com.smartbusiness.platform.common.api.BusinessException;
import org.springframework.http.HttpStatus;

/** The incident ledger deliberately has a small operational state vocabulary, not an approval workflow. */
public enum IncidentStatus {
    PENDING,
    IN_PROGRESS,
    RESOLVED,
    CLOSED;

    public static IncidentStatus require(String code) {
        try {
            return IncidentStatus.valueOf(code);
        } catch (RuntimeException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_STATUS_INVALID");
        }
    }

    public void requireResolvedAt(java.time.LocalDate resolvedAt) {
        if (this == CLOSED && resolvedAt == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_RESOLVED_AT_REQUIRED");
        }
    }
}

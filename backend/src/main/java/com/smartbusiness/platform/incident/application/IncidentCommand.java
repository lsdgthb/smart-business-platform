package com.smartbusiness.platform.incident.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;

/** Typed command after transport validation; association identifiers remain untrusted until locked server-side. */
public record IncidentCommand(
        int year,
        String title,
        LocalDate occurredOn,
        String typeCode,
        String severityCode,
        String statusCode,
        String description,
        String impactDescription,
        MoneyCents estimatedImpactCents,
        String responsiblePerson,
        String responsibleDepartment,
        String measuresTaken,
        String followUp,
        String resolution,
        LocalDate resolvedAt,
        boolean active,
        UUID departmentId,
        UUID businessGroupId,
        UUID ownerId,
        List<UUID> contractIds,
        List<UUID> budgetProjectIds,
        String version) {

    public IncidentCommand {
        contractIds = List.copyOf(contractIds == null ? List.of() : contractIds);
        budgetProjectIds = List.copyOf(budgetProjectIds == null ? List.of() : budgetProjectIds);
    }
}

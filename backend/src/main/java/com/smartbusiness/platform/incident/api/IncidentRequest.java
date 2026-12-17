package com.smartbusiness.platform.incident.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.incident.application.IncidentCommand;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Create transport request; version is deliberately not part of the creation contract. */
public record IncidentRequest(
        @NotNull @Min(1000) @Max(9999) Integer year,
        @NotBlank @Size(max = 255) String title,
        @NotNull LocalDate occurredOn,
        @NotBlank @Size(max = 64) String typeCode,
        @NotBlank @Size(max = 64) String severityCode,
        @NotBlank @Size(max = 64) String statusCode,
        @NotBlank String description,
        String impactDescription,
        MoneyCents estimatedImpactCents,
        @Size(max = 255) String responsiblePerson,
        @Size(max = 255) String responsibleDepartment,
        String measuresTaken,
        String followUp,
        String resolution,
        LocalDate resolvedAt,
        Boolean active,
        UUID departmentId,
        UUID businessGroupId,
        UUID ownerId,
        @Size(max = 500) List<UUID> contractIds,
        @Size(max = 500) List<UUID> budgetProjectIds) {

    public IncidentCommand toCommand() {
        return new IncidentCommand(year, title, occurredOn, typeCode, severityCode, statusCode, description, impactDescription,
                estimatedImpactCents, responsiblePerson, responsibleDepartment, measuresTaken, followUp, resolution, resolvedAt,
                active == null || active, departmentId, businessGroupId, ownerId, contractIds, budgetProjectIds, null);
    }
}

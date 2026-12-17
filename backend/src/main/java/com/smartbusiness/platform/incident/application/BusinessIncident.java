package com.smartbusiness.platform.incident.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.smartbusiness.platform.common.money.MoneyCents;

/** Authorized incident ledger projection, including only safe summaries of linked resources. */
public record BusinessIncident(
        UUID id,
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
        @JsonSerialize(using = ToStringSerializer.class) long version,
        List<IncidentContractSummary> contracts,
        List<IncidentBudgetProjectSummary> budgetProjects) {

    public BusinessIncident {
        contracts = List.copyOf(contracts);
        budgetProjects = List.copyOf(budgetProjects);
    }

    public record IncidentContractSummary(UUID id, String contractNumber, String name) { }

    public record IncidentBudgetProjectSummary(UUID id, String projectName) { }
}

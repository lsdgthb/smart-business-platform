package com.smartbusiness.platform.incident.api;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.incident.application.IncidentCommand;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Update transport request; version is mandatory and remains exact JSON text through the service boundary. */
public record IncidentUpdateRequest(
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
        @Size(max = 500) List<UUID> budgetProjectIds,
        @NotBlank
        @Pattern(regexp = "^(?:0|[1-9][0-9]*)$")
        @JsonDeserialize(using = CanonicalVersionDeserializer.class)
        String version) {

    public IncidentCommand toCommand() {
        return new IncidentCommand(year, title, occurredOn, typeCode, severityCode, statusCode, description, impactDescription,
                estimatedImpactCents, responsiblePerson, responsibleDepartment, measuresTaken, followUp, resolution, resolvedAt,
                active == null || active, departmentId, businessGroupId, ownerId, contractIds, budgetProjectIds, version);
    }

    /** Rejects non-text JSON tokens before Jackson can coerce them into a String request field. */
    public static final class CanonicalVersionDeserializer extends JsonDeserializer<String> {

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return (String) context.handleUnexpectedToken(String.class, parser);
            }
            String value = parser.getText();
            if (!value.matches("^(?:0|[1-9][0-9]*)$")) {
                throw context.weirdStringException(value, String.class, "Version must be a canonical nonnegative decimal string");
            }
            return value;
        }
    }
}

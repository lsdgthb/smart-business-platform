package com.smartbusiness.platform.common.audit;

import java.util.Objects;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Describes one business change that must be recorded within the caller's transaction.
 */
public record AuditCommand(
        String requestId,
        String actorId,
        String entityType,
        String entityId,
        String action,
        String outcome,
        JsonNode before,
        JsonNode after,
        JsonNode metadata,
        String requestHash,
        String responseHash) {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:@-]{0,127}");
    private static final Pattern LABEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:@/-]{0,99}");
    private static final Pattern SHA_256 = Pattern.compile("[A-Fa-f0-9]{64}");

    public AuditCommand {
        requireIdentifier(requestId, "requestId");
        requireIdentifier(actorId, "actorId");
        requireLabel(entityType, "entityType");
        requireIdentifier(entityId, "entityId");
        requireLabel(action, "action");
        requireLabel(outcome, "outcome");
        requireSha256(requestHash, "requestHash");
        requireSha256(responseHash, "responseHash");
    }

    private static void requireIdentifier(String value, String field) {
        require(value, field, IDENTIFIER);
    }

    private static void requireLabel(String value, String field) {
        require(value, field, LABEL);
    }

    private static void requireSha256(String value, String field) {
        require(value, field, SHA_256);
    }

    private static void require(String value, String field, Pattern acceptedFormat) {
        Objects.requireNonNull(value, field + " must not be null");
        if (!acceptedFormat.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " has an invalid format");
        }
    }
}

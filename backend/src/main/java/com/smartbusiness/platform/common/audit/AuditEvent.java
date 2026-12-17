package com.smartbusiness.platform.common.audit;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A persisted, redacted audit event.
 */
public record AuditEvent(
        UUID id,
        Instant occurredAt,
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
}

package com.smartbusiness.platform.common.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists a redacted failed-write audit event after the caller's business transaction rolls back. */
@Service
public class WriteFailureAuditService implements WriteFailureAuditor {

    private final AuditWriter auditWriter;
    private final ObjectMapper objectMapper;

    public WriteFailureAuditService(AuditWriter auditWriter, ObjectMapper objectMapper) {
        this.auditWriter = auditWriter;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(
            String requestId,
            String actorId,
            String entityType,
            String entityId,
            String action,
            String errorCode,
            String requestHash) {
        var metadata = objectMapper.createObjectNode();
        metadata.put("errorCode", errorCode);
        auditWriter.record(new AuditCommand(requestId, actorId, entityType, entityId, action, "FAILURE",
                objectMapper.createObjectNode(), objectMapper.createObjectNode(), metadata,
                AuditDigest.sha256(requestHash), AuditDigest.sha256(errorCode)));
    }
}

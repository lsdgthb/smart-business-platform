package com.smartbusiness.platform.iam.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.audit.AuditCommand;
import com.smartbusiness.platform.common.audit.AuditWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists security events in isolated transactions without credentials or session material. */
@Service
public class SecurityAuditService {

    private final AuditWriter auditWriter;
    private final ObjectMapper objectMapper;

    public SecurityAuditService(AuditWriter auditWriter, ObjectMapper objectMapper) {
        this.auditWriter = auditWriter;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String requestId, String actorId, String entityId, String action, String outcome) {
        String safeRequestId = safeIdentifier(requestId, "security");
        String safeActorId = safeIdentifier(actorId, "anonymous");
        String safeEntityId = safeIdentifier(entityId, safeActorId);
        auditWriter.record(new AuditCommand(
                safeRequestId,
                safeActorId,
                "iam-user",
                safeEntityId,
                action,
                outcome,
                objectMapper.createObjectNode(),
                objectMapper.createObjectNode(),
                objectMapper.createObjectNode(),
                digest(action + ":request"),
                digest(action + ":response:" + outcome)));
    }

    private static String safeIdentifier(String candidate, String fallback) {
        return candidate != null && candidate.matches("[A-Za-z0-9][A-Za-z0-9._:@-]{0,127}") ? candidate : fallback;
    }

    private static String digest(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}

package com.smartbusiness.platform.integration.mcp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartbusiness.platform.common.audit.AuditCommand;
import com.smartbusiness.platform.common.audit.AuditWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes one redacted, hash-only audit event for every authenticated MCP tool invocation. */
@Service
public class McpToolAuditService implements McpToolAuditSink {

    private final AuditWriter auditWriter;
    private final ObjectMapper objectMapper;

    public McpToolAuditService(AuditWriter auditWriter, ObjectMapper objectMapper) {
        this.auditWriter = auditWriter;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String requestId, McpServiceAccount account, String tool, JsonNode arguments, long durationMillis, int returnCount, String outcome, JsonNode response) {
        ObjectNode metadata = objectMapper.createObjectNode()
                .put("tool", McpToolNames.forExecutionAndAudit(tool))
                .put("durationMillis", Math.max(0, durationMillis))
                .put("returnCount", Math.max(0, returnCount))
                .put("outcome", outcome);
        auditWriter.record(new AuditCommand(
                safeRequestId(requestId), account.clientId().toString(), "mcp-service-account", account.keyId().toString(),
                "MCP_TOOL_CALLED", outcome, objectMapper.createObjectNode(), objectMapper.createObjectNode(), metadata,
                digest(arguments), digest(response)));
    }

    private String safeRequestId(String value) {
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._:@-]{0,127}") ? value : "mcp";
    }

    private String digest(JsonNode value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(objectMapper.writeValueAsString(value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        } catch (Exception exception) {
            throw new IllegalStateException("MCP audit JSON could not be serialized", exception);
        }
    }
}

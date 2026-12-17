package com.smartbusiness.platform.integration.mcp;

import com.fasterxml.jackson.databind.JsonNode;

/** Isolated MCP audit delivery boundary; transport must preserve the tool response when it fails. */
public interface McpToolAuditSink {

    void record(
            String requestId,
            McpServiceAccount account,
            String tool,
            JsonNode arguments,
            long durationMillis,
            int returnCount,
            String outcome,
            JsonNode response);
}

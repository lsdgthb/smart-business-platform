package com.smartbusiness.platform.integration.mcp;

import com.fasterxml.jackson.databind.JsonNode;

/** Internal normalized MCP tool result; error payloads remain MCP content rather than HTTP details. */
record McpToolResult(JsonNode payload, boolean error, int returnCount, String outcome) {
}

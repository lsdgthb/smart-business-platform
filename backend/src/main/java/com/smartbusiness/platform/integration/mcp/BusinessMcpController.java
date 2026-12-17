package com.smartbusiness.platform.integration.mcp;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartbusiness.platform.common.api.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Single remote MCP JSON-RPC endpoint. Its only authentication input is one Authorization: Bearer
 * header; no cookie, query parameter, alternate header, claimed identity, or claimed data scope is read.
 */
@RestController
@RequestMapping(path = "/mcp/v1/business-platform", produces = MediaType.APPLICATION_JSON_VALUE)
public final class BusinessMcpController {

    private static final String JSON_RPC = "2.0";
    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final Logger LOGGER = LoggerFactory.getLogger(BusinessMcpController.class);

    private final McpServiceAccountAuthenticator authenticator;
    private final McpRateLimiter rateLimiter;
    private final McpToolAdapter toolAdapter;
    private final McpToolAuditSink auditService;
    private final ObjectMapper objectMapper;

    public BusinessMcpController(
            McpServiceAccountAuthenticator authenticator,
            McpRateLimiter rateLimiter,
            McpToolAdapter toolAdapter,
            McpToolAuditSink auditService,
            ObjectMapper objectMapper) {
        this.authenticator = authenticator;
        this.rateLimiter = rateLimiter;
        this.toolAdapter = toolAdapter;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public JsonNode dispatch(@RequestHeader HttpHeaders headers, @RequestBody JsonNode request, HttpServletRequest servletRequest) {
        McpServiceAccount account = authenticator.authenticate(bearer(headers));
        if (!rateLimiter.allow(account.clientId())) return rpcError(id(request), -32029, "Request rate is limited");
        if (!validEnvelope(request)) return rpcError(id(request), -32600, "Invalid Request");

        String method = request.path("method").textValue();
        JsonNode params = request.path("params");
        return switch (method) {
            case "initialize" -> initialize(request, params);
            case "tools/list" -> toolsList(request, params, account);
            case "tools/call" -> toolsCall(request, params, account, servletRequest);
            default -> rpcError(id(request), -32601, "Method not found");
        };
    }

    private JsonNode initialize(JsonNode request, JsonNode params) {
        if (!params.isMissingNode() && (!params.isObject() || hasUnknownFields(params, "protocolVersion", "capabilities", "clientInfo"))) {
            return rpcError(id(request), -32602, "Invalid params");
        }
        ObjectNode result = objectMapper.createObjectNode().put("protocolVersion", PROTOCOL_VERSION);
        result.putObject("capabilities").putObject("tools");
        result.putObject("serverInfo").put("name", "smart-business-platform").put("version", "v1");
        return success(id(request), result);
    }

    private JsonNode toolsList(JsonNode request, JsonNode params, McpServiceAccount account) {
        if (!params.isMissingNode() && (!params.isObject() || params.size() != 0)) return rpcError(id(request), -32602, "Invalid params");
        ObjectNode result = objectMapper.createObjectNode();
        result.set("tools", toolAdapter.availableTools(account));
        return success(id(request), result);
    }

    private JsonNode toolsCall(JsonNode request, JsonNode params, McpServiceAccount account, HttpServletRequest servletRequest) {
        long startedAt = System.nanoTime();
        String tool = "unknown";
        JsonNode arguments = JsonNodeFactory.instance.objectNode();
        McpToolResult result;
        if (!params.isObject() || hasUnknownFields(params, "name", "arguments") || !params.path("name").isTextual()
                || !params.path("arguments").isObject()) {
            result = toolError("TOOL_ARGUMENTS_INVALID", "INVALID");
        } else {
            tool = McpToolNames.forExecutionAndAudit(params.path("name").textValue());
            arguments = params.path("arguments");
            result = toolAdapter.execute(account, tool, arguments);
        }
        ObjectNode response = toolResponse(id(request), result);
        long durationMillis = (System.nanoTime() - startedAt) / 1_000_000L;
        recordAuditBestEffort(requestId(servletRequest), account, tool, arguments, durationMillis, result, response);
        return response;
    }

    /** Audit availability must never rewrite a completed MCP success or tool-level denial. */
    private void recordAuditBestEffort(
            String requestId,
            McpServiceAccount account,
            String tool,
            JsonNode arguments,
            long durationMillis,
            McpToolResult result,
            JsonNode response) {
        try {
            auditService.record(requestId, account, tool, arguments, durationMillis, result.returnCount(), result.outcome(), response);
        } catch (RuntimeException exception) {
            // Intentionally omit exception and user-derived values from logs: audit failures are alertable but not client-visible.
            LOGGER.warn("MCP audit delivery failed; preserving the established tool response");
        }
    }

    private ObjectNode toolResponse(JsonNode id, McpToolResult result) {
        ObjectNode response = objectMapper.createObjectNode().put("jsonrpc", JSON_RPC);
        response.set("id", id);
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("isError", result.error());
        payload.putArray("content").addObject().put("type", "text").put("text", serialized(result.payload()));
        response.set("result", payload);
        return response;
    }

    private ObjectNode success(JsonNode id, JsonNode result) {
        ObjectNode response = objectMapper.createObjectNode().put("jsonrpc", JSON_RPC);
        response.set("id", id);
        response.set("result", result);
        return response;
    }

    private ObjectNode rpcError(JsonNode id, int code, String message) {
        ObjectNode response = objectMapper.createObjectNode().put("jsonrpc", JSON_RPC);
        response.set("id", id);
        response.putObject("error").put("code", code).put("message", message);
        return response;
    }

    private McpToolResult toolError(String code, String outcome) {
        return new McpToolResult(objectMapper.createObjectNode().put("code", code), true, 0, outcome);
    }

    private String bearer(HttpHeaders headers) {
        List<String> values = headers.get(HttpHeaders.AUTHORIZATION);
        if (values == null || values.size() != 1) throw new McpAuthenticationException();
        String value = values.getFirst();
        if (value == null || !value.matches("Bearer sbp_[A-Za-z0-9_-]{32,128}")) throw new McpAuthenticationException();
        return value.substring("Bearer ".length());
    }

    private boolean validEnvelope(JsonNode request) {
        return request != null && request.isObject() && JSON_RPC.equals(request.path("jsonrpc").textValue())
                && request.path("method").isTextual() && validId(request.path("id"));
    }

    private static boolean validId(JsonNode id) {
        return id.isMissingNode() || id.isNull() || id.isTextual() || id.isIntegralNumber();
    }

    private static JsonNode id(JsonNode request) {
        if (request != null && request.isObject() && validId(request.path("id"))) return request.path("id");
        return JsonNodeFactory.instance.nullNode();
    }

    private static boolean hasUnknownFields(JsonNode node, String... accepted) {
        java.util.Iterator<String> fields = node.fieldNames();
        while (fields.hasNext()) {
            String field = fields.next();
            if (java.util.Arrays.stream(accepted).noneMatch(field::equals)) return true;
        }
        return false;
    }

    private static String requestId(HttpServletRequest request) {
        Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
        return value instanceof String id ? id : "mcp";
    }

    private String serialized(JsonNode payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception exception) {
            throw new IllegalStateException("MCP result could not be serialized", exception);
        }
    }
}

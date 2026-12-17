package com.smartbusiness.platform.integration.mcp;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.reporting.application.MetricFilter;
import com.smartbusiness.platform.reporting.application.MetricQueryResponse;
import com.smartbusiness.platform.reporting.application.MetricQueryService;
import com.smartbusiness.platform.reporting.application.RestrictedMetricQuery;
import com.smartbusiness.platform.reporting.domain.MetricDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Sole MCP tool boundary. It validates closed JSON shapes and delegates only to restricted application
 * services; it has no Mapper, Repository, JdbcTemplate, SQL, table-name, or caller-supplied scope path.
 */
@Component
final class McpToolAdapter {

    static final String METRICS_CATALOG = "business_metrics_catalog";
    static final String METRICS_QUERY = "business_metrics_query";
    static final String RECORDS_QUERY = "business_records_query";
    static final String RECORD_GET = "business_record_get";
    private static final Logger LOGGER = LoggerFactory.getLogger(McpToolAdapter.class);

    private final MetricQueryService metricQueryService;
    private final RestrictedBusinessRecordService recordService;
    private final ObjectMapper objectMapper;

    McpToolAdapter(MetricQueryService metricQueryService, RestrictedBusinessRecordService recordService, ObjectMapper objectMapper) {
        this.metricQueryService = metricQueryService;
        this.recordService = recordService;
        this.objectMapper = objectMapper;
    }

    ArrayNode availableTools(McpServiceAccount account) {
        ArrayNode tools = objectMapper.createArrayNode();
        for (String tool : List.of(METRICS_CATALOG, METRICS_QUERY, RECORDS_QUERY, RECORD_GET)) {
            if (McpScopeMapper.allowsTool(account, tool)) tools.add(toolDefinition(tool));
        }
        return tools;
    }

    McpToolResult execute(McpServiceAccount account, String tool, JsonNode arguments) {
        if (!List.of(METRICS_CATALOG, METRICS_QUERY, RECORDS_QUERY, RECORD_GET).contains(tool)) return error("TOOL_NOT_FOUND", "DENIED");
        if (!McpScopeMapper.allowsTool(account, tool)) return error("TOOL_FORBIDDEN", "DENIED");
        try {
            return switch (tool) {
                case METRICS_CATALOG -> catalog(account, arguments);
                case METRICS_QUERY -> metricQuery(account, arguments);
                case RECORDS_QUERY -> recordsQuery(account, arguments);
                case RECORD_GET -> recordGet(account, arguments);
                default -> error("TOOL_NOT_FOUND", "DENIED");
            };
        } catch (McpToolException exception) {
            return error(exception.code(), "INVALID");
        } catch (BusinessException exception) {
            return error("TOOL_ARGUMENTS_INVALID", "INVALID");
        } catch (RuntimeException exception) {
            // The client receives only a stable error code; logs retain no arguments, records, credentials, or stack trace.
            LOGGER.warn("MCP tool execution failed: tool={} exception={}", tool, exception.getClass().getSimpleName());
            return error("TOOL_EXECUTION_FAILED", "ERROR");
        }
    }

    private McpToolResult catalog(McpServiceAccount account, JsonNode arguments) {
        requireObject(arguments, Set.of());
        List<?> metrics = metricQueryService.catalog(McpScopeMapper.permissions(account));
        return success(objectMapper.valueToTree(Map.of("metrics", metrics)), metrics.size());
    }

    private McpToolResult metricQuery(McpServiceAccount account, JsonNode arguments) {
        requireObject(arguments, Set.of("metricId", "year", "groupBy", "filters", "limit"));
        String metricId = requiredText(arguments, "metricId", 64);
        int year = requiredInt(arguments, "year");
        String groupBy = optionalText(arguments, "groupBy", 64);
        Integer limit = optionalInt(arguments, "limit");
        List<MetricFilter> filters = parseFilters(arguments.path("filters"));
        MetricDefinition definition = metricQueryService.requireDefinition(metricId);
        if (!McpScopeMapper.allowsPermission(account, definition.requiredPermission())) throw new McpToolException("TOOL_FORBIDDEN");
        MetricQueryResponse response = metricQueryService.query(
                new RestrictedMetricQuery(metricId, year, groupBy, filters, limit, null, null), account.dataScope());
        return success(objectMapper.valueToTree(response), response.rows().size());
    }

    private McpToolResult recordsQuery(McpServiceAccount account, JsonNode arguments) {
        requireObject(arguments, Set.of("recordType", "year", "statusCode", "typeCode", "severityCode", "limit"));
        requireIncidentPermission(account);
        RestrictedBusinessRecordService.RecordPage response = recordService.query(new RestrictedBusinessRecordService.RecordQuery(
                requiredText(arguments, "recordType", 32), requiredInt(arguments, "year"), optionalText(arguments, "statusCode", 64),
                optionalText(arguments, "typeCode", 64), optionalText(arguments, "severityCode", 64), optionalInt(arguments, "limit")), account.dataScope());
        return success(objectMapper.valueToTree(response), response.records().size());
    }

    private McpToolResult recordGet(McpServiceAccount account, JsonNode arguments) {
        requireObject(arguments, Set.of("recordType", "id"));
        requireIncidentPermission(account);
        UUID id;
        try {
            id = UUID.fromString(requiredText(arguments, "id", 36));
        } catch (IllegalArgumentException exception) {
            throw new McpToolException("TOOL_ARGUMENTS_INVALID");
        }
        RestrictedBusinessRecordService.Record response = recordService.get(requiredText(arguments, "recordType", 32), id, account.dataScope());
        return success(objectMapper.valueToTree(response), 1);
    }

    private void requireIncidentPermission(McpServiceAccount account) {
        if (!McpScopeMapper.allowsPermission(account, "INCIDENT_VIEW")) throw new McpToolException("TOOL_FORBIDDEN");
    }

    private ObjectNode toolDefinition(String name) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put("name", name);
        tool.put("description", switch (name) {
            case METRICS_CATALOG -> "List authorized registered business metric definitions.";
            case METRICS_QUERY -> "Query one authorized registered business metric through its constrained DSL.";
            case RECORDS_QUERY -> "Query authorized business incident summaries through a fixed record vocabulary.";
            case RECORD_GET -> "Get one authorized business incident record by identifier.";
            default -> throw new IllegalArgumentException("Unknown MCP tool");
        });
        tool.set("inputSchema", schema(name));
        return tool;
    }

    private ObjectNode schema(String name) {
        ObjectNode schema = objectMapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        ObjectNode properties = schema.putObject("properties");
        ArrayNode required = schema.putArray("required");
        switch (name) {
            case METRICS_CATALOG -> { }
            case METRICS_QUERY -> {
                properties.putObject("metricId").put("type", "string").put("maxLength", 64);
                properties.putObject("year").put("type", "integer").put("minimum", 1000).put("maximum", 9999);
                properties.putObject("groupBy").put("type", "string").put("maxLength", 64);
                properties.putObject("limit").put("type", "integer").put("minimum", 1).put("maximum", 100);
                ObjectNode filters = properties.putObject("filters").put("type", "array").put("maxItems", 10);
                ObjectNode item = filters.putObject("items").put("type", "object").put("additionalProperties", false);
                ObjectNode filterProperties = item.putObject("properties");
                filterProperties.putObject("field").put("type", "string");
                filterProperties.putObject("operator").put("type", "string");
                filterProperties.putObject("values").put("type", "array").put("maxItems", 100).putObject("items").put("type", "string");
                item.putArray("required").add("field").add("operator").add("values");
                required.add("metricId").add("year");
            }
            case RECORDS_QUERY -> {
                properties.putObject("recordType").put("type", "string").putArray("enum").add("INCIDENT");
                properties.putObject("year").put("type", "integer").put("minimum", 1000).put("maximum", 9999);
                properties.putObject("statusCode").put("type", "string").put("maxLength", 64);
                properties.putObject("typeCode").put("type", "string").put("maxLength", 64);
                properties.putObject("severityCode").put("type", "string").put("maxLength", 64);
                properties.putObject("limit").put("type", "integer").put("minimum", 1).put("maximum", 100);
                required.add("recordType").add("year");
            }
            case RECORD_GET -> {
                properties.putObject("recordType").put("type", "string").putArray("enum").add("INCIDENT");
                properties.putObject("id").put("type", "string").put("format", "uuid");
                required.add("recordType").add("id");
            }
            default -> throw new IllegalArgumentException("Unknown MCP tool");
        }
        return schema;
    }

    private List<MetricFilter> parseFilters(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) return List.of();
        if (!node.isArray() || node.size() > 10) throw invalid();
        List<MetricFilter> filters = new ArrayList<>();
        for (JsonNode value : node) {
            requireObject(value, Set.of("field", "operator", "values"));
            JsonNode values = value.path("values");
            if (!values.isArray() || values.size() > 100) throw invalid();
            List<String> strings = new ArrayList<>();
            for (JsonNode item : values) {
                if (!item.isTextual() || item.textValue().isBlank() || item.textValue().length() > 64) throw invalid();
                strings.add(item.textValue());
            }
            filters.add(new MetricFilter(requiredText(value, "field", 64), requiredText(value, "operator", 64), strings));
        }
        return List.copyOf(filters);
    }

    private static void requireObject(JsonNode node, Set<String> fields) {
        if (node == null || !node.isObject()) throw invalid();
        node.fieldNames().forEachRemaining(field -> { if (!fields.contains(field)) throw invalid(); });
    }

    private static String requiredText(JsonNode node, String field, int maximum) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.textValue().isBlank() || value.textValue().length() > maximum) throw invalid();
        return value.textValue();
    }

    private static String optionalText(JsonNode node, String field, int maximum) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual() || value.textValue().isBlank() || value.textValue().length() > maximum) throw invalid();
        return value.textValue();
    }

    private static int requiredInt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.canConvertToInt() || !value.isIntegralNumber()) throw invalid();
        return value.intValue();
    }

    private static Integer optionalInt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.canConvertToInt() || !value.isIntegralNumber()) throw invalid();
        return value.intValue();
    }

    private McpToolResult success(JsonNode payload, int returnCount) { return new McpToolResult(payload, false, returnCount, "SUCCESS"); }
    private McpToolResult error(String code, String outcome) { return new McpToolResult(objectMapper.createObjectNode().put("code", code), true, 0, outcome); }
    private static McpToolException invalid() { return new McpToolException("TOOL_ARGUMENTS_INVALID"); }
}

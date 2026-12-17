package com.smartbusiness.platform.integration.mcp;

import java.util.Set;

/** Server-owned tool-name vocabulary used for execution and audit metadata. */
final class McpToolNames {

    static final String METRICS_CATALOG = "business_metrics_catalog";
    static final String METRICS_QUERY = "business_metrics_query";
    static final String RECORDS_QUERY = "business_records_query";
    static final String RECORD_GET = "business_record_get";
    static final String UNKNOWN_TOOL = "UNKNOWN_TOOL";

    private static final Set<String> KNOWN = Set.of(METRICS_CATALOG, METRICS_QUERY, RECORDS_QUERY, RECORD_GET);

    private McpToolNames() { }

    static String forExecutionAndAudit(String candidate) {
        return KNOWN.contains(candidate) ? candidate : UNKNOWN_TOOL;
    }

    static boolean isKnown(String candidate) {
        return KNOWN.contains(candidate);
    }
}

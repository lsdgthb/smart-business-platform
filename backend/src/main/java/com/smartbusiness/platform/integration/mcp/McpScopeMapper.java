package com.smartbusiness.platform.integration.mcp;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Closed mapping from persisted client scopes to tool grants and reporting source permissions. */
final class McpScopeMapper {

    private static final Map<String, String> TOOL_SCOPES = Map.of(
            "business_metrics_catalog", "mcp:metrics:catalog",
            "business_metrics_query", "mcp:metrics:query",
            "business_records_query", "mcp:records:query",
            "business_record_get", "mcp:records:get");
    private static final Map<String, String> SOURCE_PERMISSIONS = Map.of(
            "contract:read", "CONTRACT_VIEW",
            "budget:read", "BUDGET_VIEW",
            "incident:read", "INCIDENT_VIEW");

    private McpScopeMapper() { }

    static boolean allowsTool(McpServiceAccount account, String tool) {
        return scopeMapped(account) && TOOL_SCOPES.containsKey(tool) && account.scopes().contains(TOOL_SCOPES.get(tool));
    }

    static Set<String> permissions(McpServiceAccount account) {
        Set<String> permissions = new LinkedHashSet<>();
        account.scopes().forEach(scope -> {
            String permission = SOURCE_PERMISSIONS.get(scope);
            if (permission != null) permissions.add(permission);
        });
        return Set.copyOf(permissions);
    }

    static boolean allowsPermission(McpServiceAccount account, String permission) {
        return permissions(account).contains(permission);
    }

    private static boolean scopeMapped(McpServiceAccount account) {
        return account.dataScope().isAll() || !account.dataScope().departmentIds().isEmpty()
                || !account.dataScope().businessGroupIds().isEmpty() || !account.dataScope().ownerIds().isEmpty();
    }
}

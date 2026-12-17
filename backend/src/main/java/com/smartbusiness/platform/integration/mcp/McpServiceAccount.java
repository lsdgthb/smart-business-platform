package com.smartbusiness.platform.integration.mcp;

import java.util.Set;
import java.util.UUID;

import com.smartbusiness.platform.iam.authorization.DataScopeContext;

/** Authenticated non-human client context constructed only from persisted server-side state. */
public record McpServiceAccount(UUID clientId, UUID keyId, Set<String> scopes, DataScopeContext dataScope) {
    public McpServiceAccount {
        scopes = Set.copyOf(scopes);
    }
}

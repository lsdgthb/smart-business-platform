package com.smartbusiness.platform.integration.mcp;

import org.springframework.security.authentication.InsufficientAuthenticationException;

/** Deliberately generic authentication failure that cannot reveal client or key state. */
final class McpAuthenticationException extends InsufficientAuthenticationException {
    McpAuthenticationException() {
        super("MCP bearer authentication required");
    }
}

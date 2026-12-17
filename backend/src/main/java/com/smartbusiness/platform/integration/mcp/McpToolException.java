package com.smartbusiness.platform.integration.mcp;

/** Expected tool-level rejection mapped to a safe structured text payload. */
final class McpToolException extends RuntimeException {
    private final String code;

    McpToolException(String code) {
        this.code = code;
    }

    String code() { return code; }
}

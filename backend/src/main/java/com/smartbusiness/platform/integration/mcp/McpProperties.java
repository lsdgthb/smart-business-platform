package com.smartbusiness.platform.integration.mcp;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Bounded per-service-account request rate for the remote MCP transport. */
@ConfigurationProperties("mcp")
public class McpProperties {

    private final RateLimit rateLimit = new RateLimit();

    public RateLimit getRateLimit() { return rateLimit; }

    public static final class RateLimit {
        private int maximumRequests = 120;
        private int maximumClients = 10_000;
        private Duration window = Duration.ofMinutes(1);

        public int getMaximumRequests() { return maximumRequests; }
        public void setMaximumRequests(int value) { maximumRequests = value; }
        public int getMaximumClients() { return maximumClients; }
        public void setMaximumClients(int value) { maximumClients = value; }
        public Duration getWindow() { return window; }
        public void setWindow(Duration value) { window = value; }
    }
}

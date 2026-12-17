package com.smartbusiness.platform.integration.mcp;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/** In-memory sliding-window guard keyed exclusively by the authenticated service client identifier. */
@Component
final class McpRateLimiter {

    private final McpProperties properties;
    private final Map<UUID, Deque<Instant>> requests = new ConcurrentHashMap<>();

    McpRateLimiter(McpProperties properties) {
        this.properties = properties;
    }

    boolean allow(UUID clientId) {
        Instant now = Instant.now();
        if (!requests.containsKey(clientId) && requests.size() >= properties.getRateLimit().getMaximumClients()) {
            return false;
        }
        Deque<Instant> window = requests.computeIfAbsent(clientId, ignored -> new ArrayDeque<>());
        synchronized (window) {
            Instant threshold = now.minus(properties.getRateLimit().getWindow());
            while (!window.isEmpty() && !window.peekFirst().isAfter(threshold)) window.removeFirst();
            if (window.size() >= properties.getRateLimit().getMaximumRequests()) return false;
            window.addLast(now);
            return true;
        }
    }
}

package com.smartbusiness.platform.common.audit;

import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * Produces audit-safe copies of structured payloads without relying on callers to remove secrets.
 */
@Component
final class SensitiveDataSanitizer {

    private static final String REDACTED = "[REDACTED]";
    private static final Set<String> SENSITIVE_FIELD_FRAGMENTS = Set.of(
            "password", "passphrase", "secret", "privatekey", "token", "csrf", "xsrf", "session",
            "authorization", "cookie", "apikey", "credential", "bearer");

    JsonNode sanitize(JsonNode source) {
        if (source == null || source.isNull()) {
            return source;
        }
        return sanitizeNode(source);
    }

    private JsonNode sanitizeNode(JsonNode source) {
        if (source.isObject()) {
            ObjectNode sanitized = JsonNodeFactory.instance.objectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = source.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (isSensitiveField(field.getKey())) {
                    sanitized.put(field.getKey(), REDACTED);
                } else {
                    sanitized.set(field.getKey(), sanitizeNode(field.getValue()));
                }
            }
            return sanitized;
        }
        if (source.isArray()) {
            ArrayNode sanitized = JsonNodeFactory.instance.arrayNode();
            for (JsonNode value : source) {
                sanitized.add(sanitizeNode(value));
            }
            return sanitized;
        }
        return source.deepCopy();
    }

    private boolean isSensitiveField(String fieldName) {
        String normalized = fieldName.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
        return SENSITIVE_FIELD_FRAGMENTS.stream().anyMatch(normalized::contains);
    }
}

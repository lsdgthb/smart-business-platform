package com.smartbusiness.platform.iam.key;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.audit.AuditCommand;
import com.smartbusiness.platform.common.audit.AuditWriter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** API-key lifecycle persistence. Browser authentication deliberately does not use this service. */
@Service
public class ApiKeyService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AuditWriter auditWriter;
    private final SecureRandom secureRandom = new SecureRandom();

    public ApiKeyService(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, AuditWriter auditWriter) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.auditWriter = auditWriter;
    }

    @Transactional
    public IssuedApiKey issue(UUID clientId, Set<String> scopes, Instant expiresAt) {
        UUID id = UUID.randomUUID();
        String value = generateValue();
        String prefix = value.substring(0, Math.min(16, value.length()));
        String hash = sha256(value);
        jdbcTemplate.update("""
                INSERT INTO api_key (id, client_id, prefix, secret_hash, scopes_json, status, expires_at, created_at)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, UTC_TIMESTAMP(6))
                """, id.toString(), clientId.toString(), prefix, hash, json(scopes), expiresAt);
        auditWriter.record(new AuditCommand(
                "api-key",
                "system",
                "api-key",
                id.toString(),
                "API_KEY_CREATED",
                "SUCCESS",
                objectMapper.createObjectNode(),
                objectMapper.createObjectNode(),
                objectMapper.createObjectNode().put("clientId", clientId.toString()).put("scopeCount", scopes.size()),
                sha256("api-key-create:" + id),
                sha256("api-key-create:success:" + id)));
        return new IssuedApiKey(id, prefix, value, expiresAt);
    }

    @Transactional
    public void revoke(UUID keyId) {
        jdbcTemplate.update("""
                UPDATE api_key SET status = 'REVOKED', revoked_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND status = 'ACTIVE'
                """, keyId.toString());
    }

    /** Revokes an active key and creates its replacement with a linked rotation lineage. */
    @Transactional
    public IssuedApiKey rotate(UUID keyId, Set<String> scopes, Instant expiresAt) {
        String clientId = jdbcTemplate.query("""
                SELECT client_id FROM api_key WHERE id = ? AND status = 'ACTIVE' FOR UPDATE
                """, (resultSet, rowNum) -> resultSet.getString(1), keyId.toString()).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("active API key does not exist"));
        revoke(keyId);
        return issueReplacement(UUID.fromString(clientId), scopes, expiresAt, keyId);
    }

    @Transactional
    public void markUsed(UUID keyId) {
        jdbcTemplate.update("""
                UPDATE api_key SET last_used_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND status = 'ACTIVE' AND (expires_at IS NULL OR expires_at > UTC_TIMESTAMP(6))
                """, keyId.toString());
    }

    private IssuedApiKey issueReplacement(UUID clientId, Set<String> scopes, Instant expiresAt, UUID rotatedFromId) {
        UUID id = UUID.randomUUID();
        String value = generateValue();
        String prefix = value.substring(0, Math.min(16, value.length()));
        String hash = sha256(value);
        jdbcTemplate.update("""
                INSERT INTO api_key (id, client_id, prefix, secret_hash, scopes_json, status, expires_at, created_at, rotated_from_id)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, UTC_TIMESTAMP(6), ?)
                """, id.toString(), clientId.toString(), prefix, hash, json(scopes), expiresAt, rotatedFromId.toString());
        auditWriter.record(new AuditCommand(
                "api-key", "system", "api-key", id.toString(), "API_KEY_ROTATED", "SUCCESS",
                objectMapper.createObjectNode(), objectMapper.createObjectNode(),
                objectMapper.createObjectNode().put("clientId", clientId.toString()).put("scopeCount", scopes.size()),
                sha256("api-key-rotate:" + id), sha256("api-key-rotate:success:" + id)));
        return new IssuedApiKey(id, prefix, value, expiresAt);
    }

    private String generateValue() {
        byte[] random = new byte[32];
        secureRandom.nextBytes(random);
        return "sbp_" + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    private String json(Set<String> scopes) {
        try {
            return objectMapper.writeValueAsString(Set.copyOf(scopes));
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("API key scopes could not be serialized", exception);
        }
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}

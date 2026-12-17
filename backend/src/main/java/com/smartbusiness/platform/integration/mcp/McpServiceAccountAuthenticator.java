package com.smartbusiness.platform.integration.mcp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resolves only active, unexpired persisted key hashes; raw bearer values never leave this method. */
@Service
public class McpServiceAccountAuthenticator {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public McpServiceAccountAuthenticator(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public McpServiceAccount authenticate(String bearerValue) {
        String hash = sha256(bearerValue);
        jdbcTemplate.update("""
                UPDATE api_key SET status = 'EXPIRED'
                WHERE secret_hash = ? AND status = 'ACTIVE' AND expires_at IS NOT NULL AND expires_at <= UTC_TIMESTAMP(6)
                """, hash);
        List<KeyRow> rows = jdbcTemplate.query("""
                SELECT k.id, k.client_id, k.scopes_json
                FROM api_key k JOIN api_client c ON c.id = k.client_id
                WHERE k.secret_hash = ? AND k.status = 'ACTIVE' AND c.status = 'ACTIVE'
                  AND (k.expires_at IS NULL OR k.expires_at > UTC_TIMESTAMP(6))
                """, this::keyRow, hash);
        if (rows.size() != 1) throw new McpAuthenticationException();
        KeyRow key = rows.getFirst();
        jdbcTemplate.update("UPDATE api_key SET last_used_at = UTC_TIMESTAMP(6) WHERE id = ?", key.keyId().toString());
        return new McpServiceAccount(key.clientId(), key.keyId(), scopes(key.scopesJson()), loadScope(key.clientId()));
    }

    private KeyRow keyRow(ResultSet resultSet, int ignored) throws SQLException {
        return new KeyRow(UUID.fromString(resultSet.getString("id")), UUID.fromString(resultSet.getString("client_id")),
                resultSet.getString("scopes_json"));
    }

    private Set<String> scopes(String value) {
        try {
            Set<String> parsed = objectMapper.readValue(value, new TypeReference<Set<String>>() { });
            return parsed == null ? Set.of() : Set.copyOf(parsed);
        } catch (Exception exception) {
            throw new McpAuthenticationException();
        }
    }

    private DataScopeContext loadScope(UUID clientId) {
        List<ScopeRow> rows = jdbcTemplate.query("SELECT scope_type, scope_target_id FROM api_client_data_scope WHERE client_id = ?",
                (resultSet, ignored) -> new ScopeRow(resultSet.getString(1), resultSet.getString(2)), clientId.toString());
        if (rows.isEmpty()) return DataScopeContext.denyAll();
        boolean all = false;
        Set<UUID> departments = new LinkedHashSet<>();
        Set<UUID> businessGroups = new LinkedHashSet<>();
        Set<UUID> owners = new LinkedHashSet<>();
        try {
            for (ScopeRow row : rows) {
                switch (row.type()) {
                    case "ALL" -> all = true;
                    case "DEPARTMENT" -> departments.add(UUID.fromString(row.targetId()));
                    case "BUSINESS_GROUP" -> businessGroups.add(UUID.fromString(row.targetId()));
                    case "OWNER" -> owners.add(UUID.fromString(row.targetId()));
                    default -> { return DataScopeContext.denyAll(); }
                }
            }
            return DataScopeContext.of(all, departments, businessGroups, owners);
        } catch (RuntimeException exception) {
            return DataScopeContext.denyAll();
        }
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record KeyRow(UUID keyId, UUID clientId, String scopesJson) { }
    private record ScopeRow(String type, String targetId) { }
}

package com.smartbusiness.platform.integration.mcp;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.iam.key.ApiKeyService;
import com.smartbusiness.platform.iam.key.IssuedApiKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.aop.support.AopUtils;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real HTTP contract for the bearer-only MCP adapter. The production regressions this class catches
 * are accidental cookie/key-channel authentication, discovery or execution without an explicit
 * tool/source scope, and accepting caller-supplied scope or SQL-shaped arguments.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(BusinessMcpIT.AuditFailureConfiguration.class)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class BusinessMcpIT {

    private static final UUID VISIBLE_DEPARTMENT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID HIDDEN_DEPARTMENT = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("iam.session.development-allow-insecure-cookie", () -> true);
        registry.add("mcp.rate-limit.maximum-requests", () -> 10);
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ApiKeyService apiKeyService;
    @Autowired private TestRestTemplate rest;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private McpServiceAccountAuthenticator authenticator;
    @Autowired @Qualifier("mcpToolAuditService") private McpToolAuditSink productionAuditSink;
    @Autowired private FailingMcpToolAuditSink failingMcpToolAuditSink;
    @LocalServerPort private int port;

    private IssuedApiKey fullAccessKey;
    private IssuedApiKey catalogOnlyKey;

    @BeforeEach
    void setUp() {
        failingMcpToolAuditSink.setFailing(false);
        jdbcTemplate.update("DELETE FROM audit_event");
        jdbcTemplate.update("DELETE FROM api_key");
        jdbcTemplate.update("DELETE FROM api_client_data_scope");
        jdbcTemplate.update("DELETE FROM api_client");
        jdbcTemplate.update("DELETE FROM business_incident");
        seedIncidents();

        fullAccessKey = issueClient("mcp-full-" + UUID.randomUUID(), Set.of(
                "mcp:metrics:catalog", "mcp:metrics:query", "mcp:records:query", "mcp:records:get", "incident:read"));
        catalogOnlyKey = issueClient("mcp-catalog-" + UUID.randomUUID(), Set.of("mcp:metrics:catalog", "incident:read"));
    }

    @Test
    void exposesProxyableTransactionalAuthenticatorAndAuditServices() {
        assertTrue(AopUtils.isAopProxy(authenticator));
        assertTrue(AopUtils.isAopProxy(productionAuditSink));
    }

    @Test
    void requiresAuthorizationBearerAndRejectsAlternateKeyChannels() {
        Map<String, Object> initialize = rpc("init-1", "initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of()));

        ResponseEntity<JsonNode> noAuthorization = post(initialize, jsonHeaders());
        assertEquals(HttpStatus.UNAUTHORIZED, noAuthorization.getStatusCode());
        assertEquals("AUTH_REQUIRED", noAuthorization.getBody().path("code").asText());

        HttpHeaders apiKeyHeader = jsonHeaders();
        apiKeyHeader.set("X-Api-Key", fullAccessKey.value());
        assertEquals(HttpStatus.UNAUTHORIZED, post(initialize, apiKeyHeader).getStatusCode());

        assertEquals(HttpStatus.UNAUTHORIZED, rest.exchange(url("?api_key=" + fullAccessKey.value()), HttpMethod.POST,
                new HttpEntity<>(initialize, jsonHeaders()), JsonNode.class).getStatusCode());
    }

    @Test
    void initializesAndDiscoversOnlyExplicitlyAuthorizedTools() {
        ResponseEntity<JsonNode> initialize = post(rpc("init-2", "initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of())),
                bearer(fullAccessKey));
        assertEquals(HttpStatus.OK, initialize.getStatusCode());
        assertEquals("2.0", initialize.getBody().path("jsonrpc").asText());
        assertEquals("init-2", initialize.getBody().path("id").asText());
        assertEquals("2025-06-18", initialize.getBody().path("result").path("protocolVersion").asText());
        assertTrue(initialize.getBody().path("result").path("capabilities").has("tools"));

        ResponseEntity<JsonNode> list = post(rpc("tools-1", "tools/list", Map.of()), bearer(catalogOnlyKey));
        assertEquals(HttpStatus.OK, list.getStatusCode());
        List<String> names = toolNames(list.getBody());
        assertEquals(List.of("business_metrics_catalog"), names);
        JsonNode tool = list.getBody().path("result").path("tools").get(0);
        assertTrue(tool.path("inputSchema").isObject());
        assertFalse(tool.toString().contains(fullAccessKey.value()));
    }

    @Test
    void deniesClientsWithoutAnExplicitServerSideDataScopeMapping() throws Exception {
        IssuedApiKey unmapped = issueUnmappedClient("mcp-unmapped-" + UUID.randomUUID(), Set.of("mcp:metrics:query", "incident:read"));

        ResponseEntity<JsonNode> tools = post(rpc("unmapped-list", "tools/list", Map.of()), bearer(unmapped));
        assertEquals(HttpStatus.OK, tools.getStatusCode());
        assertTrue(tools.getBody().path("result").path("tools").isEmpty());

        ResponseEntity<JsonNode> call = call(unmapped, "business_metrics_query", Map.of(
                "metricId", "INCIDENT_ESTIMATED_IMPACT", "year", 2026));
        assertTrue(call.getBody().path("result").path("isError").asBoolean());
        assertEquals("TOOL_FORBIDDEN", toolText(call.getBody()).path("code").asText());
    }

    @Test
    void runsWhitelistedMetricAndRecordCallsWithServerDerivedScopeAndJsonTextResults() throws Exception {
        ResponseEntity<JsonNode> metric = call(fullAccessKey, "business_metrics_query", Map.of(
                "metricId", "INCIDENT_ESTIMATED_IMPACT", "year", 2026, "limit", 10));
        assertEquals(HttpStatus.OK, metric.getStatusCode());
        assertFalse(metric.getBody().path("result").path("isError").asBoolean());
        JsonNode metricText = toolText(metric.getBody());
        assertEquals("INCIDENT_ESTIMATED_IMPACT", metricText.path("metricId").asText());
        assertEquals("300", metricText.path("rows").get(0).path("amountCents").asText());
        assertEquals("DEPARTMENT", metricText.path("scope").path("kind").asText());
        assertEquals(VISIBLE_DEPARTMENT.toString(), metricText.path("scope").path("departmentIds").get(0).asText());

        ResponseEntity<JsonNode> records = call(fullAccessKey, "business_records_query", Map.of(
                "recordType", "INCIDENT", "year", 2026, "limit", 10));
        assertEquals(HttpStatus.OK, records.getStatusCode());
        assertFalse(records.getBody().path("result").path("isError").asBoolean());
        JsonNode recordText = toolText(records.getBody());
        assertEquals(1, recordText.path("records").size());
        assertEquals("visible incident", recordText.path("records").get(0).path("title").asText());
        assertEquals("300", recordText.path("records").get(0).path("estimatedImpactCents").asText());

        String visibleId = recordText.path("records").get(0).path("id").asText();
        ResponseEntity<JsonNode> record = call(fullAccessKey, "business_record_get", Map.of("recordType", "INCIDENT", "id", visibleId));
        assertEquals(HttpStatus.OK, record.getStatusCode());
        assertFalse(record.getBody().path("result").path("isError").asBoolean());
        assertEquals(visibleId, toolText(record.getBody()).path("id").asText());

        Integer auditCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action = 'MCP_TOOL_CALLED'", Integer.class);
        assertTrue(auditCount != null && auditCount >= 3);
        String audit = jdbcTemplate.queryForObject("SELECT metadata_json FROM audit_event WHERE action = 'MCP_TOOL_CALLED' LIMIT 1", String.class);
        assertFalse(audit.contains(fullAccessKey.value()));
    }

    @Test
    void returnsJsonRpcAndToolErrorsWithoutExposingCredentialsOrUnauthorizedData() throws Exception {
        ResponseEntity<JsonNode> unsupportedMethod = post(rpc("method-1", "resources/list", Map.of()), bearer(fullAccessKey));
        assertEquals(HttpStatus.OK, unsupportedMethod.getStatusCode());
        assertEquals(-32601, unsupportedMethod.getBody().path("error").path("code").asInt());
        assertFalse(unsupportedMethod.getBody().toString().contains(fullAccessKey.value()));

        ResponseEntity<JsonNode> unknownTool = call(fullAccessKey, "drop_everything", Map.of());
        assertTrue(unknownTool.getBody().path("result").path("isError").asBoolean());
        assertEquals("TOOL_NOT_FOUND", toolText(unknownTool.getBody()).path("code").asText());

        ResponseEntity<JsonNode> missingScope = call(catalogOnlyKey, "business_metrics_query", Map.of(
                "metricId", "INCIDENT_ESTIMATED_IMPACT", "year", 2026));
        assertTrue(missingScope.getBody().path("result").path("isError").asBoolean());
        assertEquals("TOOL_FORBIDDEN", toolText(missingScope.getBody()).path("code").asText());

        ResponseEntity<JsonNode> callerScope = call(fullAccessKey, "business_metrics_query", Map.of(
                "metricId", "INCIDENT_ESTIMATED_IMPACT", "year", 2026,
                "dataScope", Map.of("kind", "ALL")));
        assertTrue(callerScope.getBody().path("result").path("isError").asBoolean());
        assertEquals("TOOL_ARGUMENTS_INVALID", toolText(callerScope.getBody()).path("code").asText());

        ResponseEntity<JsonNode> sqlInput = call(fullAccessKey, "business_records_query", Map.of(
                "recordType", "INCIDENT", "year", 2026, "sql", "SELECT * FROM business_incident"));
        assertTrue(sqlInput.getBody().path("result").path("isError").asBoolean());
        assertEquals("TOOL_ARGUMENTS_INVALID", toolText(sqlInput.getBody()).path("code").asText());
    }

    @Test
    void retainsSuccessfulToolResultWhenAuditSinkFails() throws Exception {
        failingMcpToolAuditSink.setFailing(true);
        try {
            ResponseEntity<JsonNode> response = call(fullAccessKey, "business_metrics_query", Map.of(
                    "metricId", "INCIDENT_ESTIMATED_IMPACT", "year", 2026, "limit", 10));

            assertEquals(HttpStatus.OK, response.getStatusCode());
            assertFalse(response.getBody().path("result").path("isError").asBoolean());
            assertEquals("300", toolText(response.getBody()).path("rows").get(0).path("amountCents").asText());
        } finally {
            failingMcpToolAuditSink.setFailing(false);
        }
    }

    @Test
    void retainsToolErrorWhenAuditSinkFails() throws Exception {
        failingMcpToolAuditSink.setFailing(true);
        try {
            ResponseEntity<JsonNode> response = call(fullAccessKey, "not_a_registered_tool", Map.of());

            assertEquals(HttpStatus.OK, response.getStatusCode());
            assertTrue(response.getBody().path("result").path("isError").asBoolean());
            assertEquals("TOOL_NOT_FOUND", toolText(response.getBody()).path("code").asText());
        } finally {
            failingMcpToolAuditSink.setFailing(false);
        }
    }

    @Test
    void neverPersistsBearerWhenItIsSuppliedAsAnUnknownToolName() throws Exception {
        ResponseEntity<JsonNode> response = call(fullAccessKey, fullAccessKey.value(), Map.of());

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody().path("result").path("isError").asBoolean());
        assertEquals("TOOL_NOT_FOUND", toolText(response.getBody()).path("code").asText());
        String audit = jdbcTemplate.queryForObject("""
                SELECT metadata_json FROM audit_event
                WHERE action = 'MCP_TOOL_CALLED' ORDER BY occurred_at DESC LIMIT 1
                """, String.class);
        assertNotNull(audit);
        assertFalse(audit.contains(fullAccessKey.value()));
        assertTrue(audit.contains("UNKNOWN_TOOL"));
    }

    @Test
    void rateLimitsEachAuthenticatedClientIndependently() {
        IssuedApiKey limited = issueClient("mcp-rate-" + UUID.randomUUID(), Set.of("mcp:metrics:catalog", "incident:read"));
        for (int attempt = 0; attempt < 10; attempt++) {
            assertEquals(HttpStatus.OK, post(rpc("rate-" + attempt, "tools/list", Map.of()), bearer(limited)).getStatusCode());
        }

        ResponseEntity<JsonNode> rejected = post(rpc("rate-over", "tools/list", Map.of()), bearer(limited));
        assertEquals(HttpStatus.OK, rejected.getStatusCode());
        assertEquals(-32029, rejected.getBody().path("error").path("code").asInt());
    }

    @Test
    void rejectsRevokedAndExpiredKeysAndNeverPersistsTheirRawValue() {
        apiKeyService.revoke(fullAccessKey.id());
        assertEquals(HttpStatus.UNAUTHORIZED, post(rpc("revoked", "tools/list", Map.of()), bearer(fullAccessKey)).getStatusCode());

        IssuedApiKey expired = issueClient("mcp-expired-" + UUID.randomUUID(), Set.of("mcp:metrics:catalog", "incident:read"),
                Instant.parse("2020-01-01T00:00:00Z"));
        assertEquals(HttpStatus.UNAUTHORIZED, post(rpc("expired", "tools/list", Map.of()), bearer(expired)).getStatusCode());

        String persisted = jdbcTemplate.queryForObject("SELECT CONCAT(prefix, ':', secret_hash, ':', scopes_json) FROM api_key WHERE id = ?",
                String.class, fullAccessKey.id().toString());
        assertNotNull(persisted);
        assertFalse(persisted.contains(fullAccessKey.value()));
    }

    private IssuedApiKey issueClient(String clientName, Set<String> scopes) {
        return issueClient(clientName, scopes, Instant.parse("2027-01-01T00:00:00Z"));
    }

    private IssuedApiKey issueClient(String clientName, Set<String> scopes, Instant expiresAt) {
        UUID clientId = insertClient(clientName);
        jdbcTemplate.update("INSERT INTO api_client_data_scope (id, client_id, scope_type, scope_target_id, created_at) VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))",
                UUID.randomUUID().toString(), clientId.toString(), VISIBLE_DEPARTMENT.toString());
        return apiKeyService.issue(clientId, scopes, expiresAt);
    }

    private IssuedApiKey issueUnmappedClient(String clientName, Set<String> scopes) {
        return apiKeyService.issue(insertClient(clientName), scopes, Instant.parse("2027-01-01T00:00:00Z"));
    }

    private UUID insertClient(String clientName) {
        UUID clientId = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO api_client (id, client_name, status, created_at, updated_at) VALUES (?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                clientId.toString(), clientName);
        return clientId;
    }

    private void seedIncidents() {
        insertIncident("visible incident", VISIBLE_DEPARTMENT, 300L);
        insertIncident("hidden incident", HIDDEN_DEPARTMENT, 700L);
    }

    private void insertIncident(String title, UUID department, long impact) {
        jdbcTemplate.update("""
                INSERT INTO business_incident (id, fiscal_year, title, occurred_on, type_code, severity_code, status_code,
                                               description, estimated_impact_cents, active, department_id, version,
                                               created_at, created_by, updated_at, updated_by)
                VALUES (?, 2026, ?, '2026-02-10', 'OPERATIONAL', 'HIGH', 'PENDING', 'mcp fixture', ?, TRUE, ?, 0,
                        UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM')
                """, UUID.randomUUID().toString(), title, impact, department.toString());
    }

    private ResponseEntity<JsonNode> call(IssuedApiKey key, String name, Map<String, Object> arguments) {
        return post(rpc("call-" + name, "tools/call", Map.of("name", name, "arguments", arguments)), bearer(key));
    }

    private JsonNode toolText(JsonNode response) throws Exception {
        JsonNode result = response.path("result");
        assertTrue(result.path("content").isArray());
        assertEquals("text", result.path("content").get(0).path("type").asText());
        String text = result.path("content").get(0).path("text").asText();
        assertFalse(text.isBlank());
        return objectMapper.readTree(text);
    }

    private static List<String> toolNames(JsonNode response) {
        return response.path("result").path("tools").valueStream().map(tool -> tool.path("name").asText()).toList();
    }

    private Map<String, Object> rpc(String id, String method, Map<String, Object> params) {
        return Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", params);
    }

    private ResponseEntity<JsonNode> post(Map<String, Object> body, HttpHeaders headers) {
        return rest.exchange(url(""), HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private HttpHeaders bearer(IssuedApiKey key) {
        HttpHeaders headers = jsonHeaders();
        headers.setBearerAuth(key.value());
        return headers;
    }

    private static HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private String url(String suffix) {
        return "http://localhost:" + port + "/mcp/v1/business-platform" + suffix;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AuditFailureConfiguration {
        @Bean
        @Primary
        FailingMcpToolAuditSink failingMcpToolAuditSink(
                @Qualifier("mcpToolAuditService") McpToolAuditSink delegate) {
            return new FailingMcpToolAuditSink(delegate);
        }
    }

    static final class FailingMcpToolAuditSink implements McpToolAuditSink {
        private final McpToolAuditSink delegate;
        private final AtomicBoolean failing = new AtomicBoolean();

        FailingMcpToolAuditSink(McpToolAuditSink delegate) {
            this.delegate = delegate;
        }

        void setFailing(boolean value) {
            failing.set(value);
        }

        @Override
        public void record(String requestId, McpServiceAccount account, String tool, JsonNode arguments,
                           long durationMillis, int returnCount, String outcome, JsonNode response) {
            if (failing.get()) throw new IllegalStateException("test audit sink failure");
            delegate.record(requestId, account, tool, arguments, durationMillis, returnCount, outcome, response);
        }
    }
}

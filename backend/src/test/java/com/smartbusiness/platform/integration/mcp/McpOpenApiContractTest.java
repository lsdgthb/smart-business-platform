package com.smartbusiness.platform.integration.mcp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlMapFactoryBean;
import org.springframework.core.io.FileSystemResource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the OpenAPI 3.1 response composition consumed by strict clients. A broad object branch
 * would overlap a Tool Result and make every runtime tools/call response fail JSON Schema oneOf.
 */
class McpOpenApiContractTest {

    @Test
    void definesMutuallyExclusiveSuccessToolAndErrorResponseBranches() {
        Map<String, Object> schemas = schemas();
        Map<String, Object> response = map(schemas.get("McpJsonRpcResponse"));

        assertEquals(List.of(ref("McpJsonRpcSuccess"), ref("McpJsonRpcError")), response.get("oneOf"));
        assertClosedRequired(map(schemas.get("McpJsonRpcSuccess")), "jsonrpc", "id", "result");
        assertClosedRequired(map(schemas.get("McpJsonRpcError")), "jsonrpc", "id", "error");

        Object resultSchema = map(map(schemas.get("McpJsonRpcSuccess")).get("properties")).get("result");
        Map<String, Object> result = map(resultSchema);
        assertEquals(List.of(ref("McpInitializeResult"), ref("McpToolsListResult"), ref("McpToolResult")), result.get("oneOf"));
        assertClosedRequired(map(schemas.get("McpToolResult")), "isError", "content");
        assertFalse(map(schemas.get("McpInitializeResult")).containsKey("content"));
        assertFalse(map(schemas.get("McpToolsListResult")).containsKey("content"));
    }

    @Test
    void publishesTheMonthFreeBudgetDetailWriteAndAdditiveReadContract() {
        Map<String, Object> document = document();
        Map<String, Object> paths = map(document.get("paths"));
        String path = "/api/v1/budget-years/{year}/projects/detail-batch-save";
        assertTrue(paths.containsKey(path));
        Map<String, Object> operation = map(map(paths.get(path)).get("post"));
        assertEquals("batchSaveBudgetDetailProjects", operation.get("operationId"));
        Map<String, Object> content = map(map(operation.get("requestBody")).get("content"));
        assertEquals(ref("BudgetDetailProjectBatchSaveRequest"),
                map(map(content.get("application/json")).get("schema")));
        Map<String, Object> responses = map(operation.get("responses"));
        for (String status : List.of("401", "403", "409", "422")) {
            assertTrue(responses.containsKey(status), "missing response " + status);
        }

        Map<String, Object> schemas = map(map(document.get("components")).get("schemas"));
        assertEquals("string", map(schemas.get("Version")).get("type"));
        assertEquals(List.of("LEGACY", "DETAIL"), map(schemas.get("BudgetModelVersion")).get("enum"));

        Map<String, Object> projectInput = map(schemas.get("BudgetDetailProjectUpsertRequest"));
        Map<String, Object> projectInputProperties = map(projectInput.get("properties"));
        assertFalse(projectInputProperties.containsKey("annualExpectedExpenditureCents"));
        assertFalse(projectInputProperties.containsKey("monthCode"));
        assertEquals(ref("BudgetModelVersion"), map(projectInputProperties.get("modelVersion")));
        assertVersionOrNull(projectInputProperties.get("version"));

        Map<String, Object> detailInput = map(schemas.get("BudgetContractDetailUpsertRequest"));
        Map<String, Object> detailInputProperties = map(detailInput.get("properties"));
        assertTrue(list(detailInput.get("required")).contains("contractFiscalYear"));
        assertFalse(detailInputProperties.containsKey("monthCode"));
        assertFalse(detailInputProperties.containsKey("includedInAnnualBudgetCents"));
        assertNullableRef(detailInputProperties.get("paymentAmountCents"), "NonnegativeMoneyAmount");
        assertVersionOrNull(detailInputProperties.get("version"));

        Map<String, Object> projectOutputProperties = map(map(schemas.get("BudgetProject")).get("properties"));
        assertEquals(true, map(projectOutputProperties.get("annualExpectedExpenditureCents")).get("readOnly"));
        assertEquals(ref("BudgetContractDetail"),
                map(map(projectOutputProperties.get("contractDetails")).get("items")));
        Map<String, Object> detailOutputProperties = map(map(schemas.get("BudgetContractDetail")).get("properties"));
        assertEquals(true, map(detailOutputProperties.get("includedInAnnualBudgetCents")).get("readOnly"));
        assertEquals("#/components/schemas/NonnegativeMoneyAmount",
                map(detailOutputProperties.get("includedInAnnualBudgetCents")).get("$ref"));
    }

    @Test
    void publishesExplicitBudgetWorkbookVersionsWhileRoutingUploadsByEnvelope() {
        Map<String, Object> paths = map(document().get("paths"));
        Map<String, Object> template = map(map(paths.get("/api/v1/import-export/templates/{module}")).get("get"));
        Map<String, Object> templateVersion = parameter(template, "version");
        assertEquals(List.of(2, 3), list(map(templateVersion.get("schema")).get("enum")));
        assertTrue(map(template.get("responses")).containsKey("422"));

        Map<String, Object> budgetExport = map(map(paths.get("/api/v1/import-export/budget-years/{year}/export")).get("get"));
        Map<String, Object> exportVersion = parameter(budgetExport, "version");
        assertEquals(3, map(exportVersion.get("schema")).get("default"));
        assertEquals(List.of(2, 3), list(map(exportVersion.get("schema")).get("enum")));

        Map<String, Object> contractExport = map(map(paths.get("/api/v1/import-export/contract-years/{year}/export")).get("get"));
        Map<String, Object> contractVersion = parameter(contractExport, "version");
        assertEquals(3, map(contractVersion.get("schema")).get("default"));
        assertEquals(List.of(2, 3), list(map(contractVersion.get("schema")).get("enum")));
        assertEquals("exportReadableBudgetWorkbook", operationId(paths,
                "/api/v1/business-exports/budget-years/{year}", "get"));
        assertEquals("exportReadableContractWorkbook", operationId(paths,
                "/api/v1/business-exports/contract-years/{year}", "get"));
        Map<String, Object> upload = map(map(paths.get("/api/v1/import-jobs")).get("post"));
        assertFalse(hasParameter(upload, "version"));
    }

    @Test
    void publishesBidirectionalPaymentAllocationContractsWithStringMoneyAndVersions() {
        Map<String, Object> document = document();
        Map<String, Object> paths = map(document.get("paths"));
        assertEquals("getPaymentAllocationSource", operationId(paths,
                "/api/v1/contract-years/{contractYear}/execution-lines/{executionLineId}/payment-allocations", "get"));
        assertEquals("listPaymentAllocationTargets", operationId(paths,
                "/api/v1/contract-years/{contractYear}/execution-lines/{executionLineId}/allocation-targets", "get"));
        assertEquals("getPaymentAllocationTarget", operationId(paths,
                "/api/v1/budget-years/{budgetYear}/contract-details/{detailId}/payment-allocations", "get"));
        assertEquals("listPaymentAllocationSources", operationId(paths,
                "/api/v1/budget-years/{budgetYear}/contract-details/{detailId}/allocation-sources", "get"));

        Map<String, Object> schemas = map(map(document.get("components")).get("schemas"));
        assertEquals(List.of(ref("LegacyPaymentAllocationRequest"), ref("ContractDetailPaymentAllocationRequest")),
                list(map(schemas.get("PaymentAllocationRequest")).get("oneOf")));
        Map<String, Object> detailRequest = map(schemas.get("ContractDetailPaymentAllocationRequest"));
        assertTrue(list(detailRequest.get("required")).containsAll(
                List.of("targetModel", "budgetContractDetailId", "executionLineId", "allocationAmountCents")));
        assertEquals(List.of("CONTRACT_DETAIL"), list(map(map(detailRequest.get("properties")).get("targetModel")).get("enum")));

        assertStringRef(map(schemas.get("PaymentAllocationResponse")), "version", "Version");
        assertStringRef(map(schemas.get("PaymentAllocationResponse")), "sourcePaymentAmountCents", "NonnegativeMoneyAmount");
        assertStringRef(map(schemas.get("PaymentAllocationSourceView")), "allocatedAmountCents", "NonnegativeMoneyAmount");
        assertStringRef(map(schemas.get("PaymentAllocationTargetAllocation")), "version", "Version");
        assertStringRef(map(schemas.get("PaymentAllocationTargetAllocation")),
                "sourceRemainingUnallocatedCents", "NonnegativeMoneyAmount");
        assertStringRef(map(schemas.get("PaymentAllocationSourceOption")), "sourceVersion", "Version");
    }

    private static Object operationId(Map<String, Object> paths, String path, String method) {
        return map(map(paths.get(path)).get(method)).get("operationId");
    }

    private static void assertStringRef(Map<String, Object> schema, String property, String schemaName) {
        assertEquals(ref(schemaName), map(map(schema.get("properties")).get(property)));
    }

    private static Map<String, Object> parameter(Map<String, Object> operation, String name) {
        return list(operation.get("parameters")).stream().map(McpOpenApiContractTest::map)
                .filter(parameter -> name.equals(parameter.get("name"))).findFirst()
                .orElseThrow(() -> new AssertionError("Missing parameter " + name));
    }

    private static boolean hasParameter(Map<String, Object> operation, String name) {
        return list(operation.get("parameters")).stream().map(McpOpenApiContractTest::map)
                .anyMatch(parameter -> name.equals(parameter.get("name")));
    }

    private static void assertVersionOrNull(Object schemaValue) {
        assertNullableRef(schemaValue, "Version");
    }

    private static void assertNullableRef(Object schemaValue, String schemaName) {
        List<Object> branches = list(map(schemaValue).get("oneOf"));
        assertEquals(ref(schemaName), map(branches.get(0)));
        assertEquals("null", map(branches.get(1)).get("type"));
    }

    private static void assertClosedRequired(Map<String, Object> schema, String... required) {
        assertEquals(false, schema.get("additionalProperties"));
        assertEquals(List.of(required), schema.get("required"));
        assertTrue(schema.containsKey("properties"));
    }

    private static Map<String, Object> schemas() {
        return map(map(document().get("components")).get("schemas"));
    }

    private static Map<String, Object> document() {
        YamlMapFactoryBean yaml = new YamlMapFactoryBean();
        yaml.setResources(new FileSystemResource(openApiPath()));
        return map(yaml.getObject());
    }

    private static Path openApiPath() {
        Path fromBackend = Path.of("..", "api", "openapi.yaml").toAbsolutePath().normalize();
        if (Files.exists(fromBackend)) return fromBackend;
        return Path.of("api", "openapi.yaml").toAbsolutePath().normalize();
    }

    private static Map<String, Object> ref(String name) {
        return Map.of("$ref", "#/components/schemas/" + name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw new AssertionError("Expected YAML object");
        return (Map<String, Object>) map;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        if (!(value instanceof List<?> list)) throw new AssertionError("Expected YAML array");
        return (List<Object>) list;
    }
}

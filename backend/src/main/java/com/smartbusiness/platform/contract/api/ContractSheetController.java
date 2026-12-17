package com.smartbusiness.platform.contract.api;

import java.io.IOException;
import java.util.List;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.api.SubmittedEditableCellCounter;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.audit.WriteFailureAuditor;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.contract.application.ContractApplicationService;
import com.smartbusiness.platform.contract.application.ContractSheetBatchSaveResponse;
import com.smartbusiness.platform.contract.application.ContractSheetPage;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** HTTP adapter for the annual contract-sheet operations defined by the OpenAPI contract. */
@RestController
@RequestMapping(path = "/api/v1/contract-years/{year}/sheet", produces = MediaType.APPLICATION_JSON_VALUE)
public class ContractSheetController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ContractSheetController.class);

    private final ContractApplicationService contractApplicationService;
    private final AuthorizationGuard authorizationGuard;
    private final WriteFailureAuditor writeFailureAuditor;
    private final ObjectMapper objectMapper;

    public ContractSheetController(
            ContractApplicationService contractApplicationService,
            AuthorizationGuard authorizationGuard,
            WriteFailureAuditor writeFailureAuditor,
            ObjectMapper objectMapper) {
        this.contractApplicationService = contractApplicationService;
        this.authorizationGuard = authorizationGuard;
        this.writeFailureAuditor = writeFailureAuditor;
        this.objectMapper = objectMapper;
    }

    @PostMapping(path = "/query", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ContractSheetPage query(
            @PathVariable int year,
            @Valid @RequestBody ContractSheetQueryRequest request) {
        return contractApplicationService.query(year, request.toQuery());
    }

    @PostMapping(path = "/batch-save", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ContractSheetBatchSaveResponse batchSave(
            @PathVariable int year,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        return batchSave(year, idempotencyKey, rawRequest, false);
    }

    @PostMapping(path = "/clause-batch-save", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ContractSheetBatchSaveResponse saveLedger(
            @PathVariable int year,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        return batchSave(year, idempotencyKey, rawRequest, true);
    }

    private ContractSheetBatchSaveResponse batchSave(int year, String idempotencyKey, JsonNode rawRequest, boolean clauseLedger) {
        Actor actor = new Actor(authorizationGuard.requireAuthenticated().userId().toString());
        String hash = AuditDigest.sha256(rawRequest.toString());
        if (clauseLedger) validateLedgerVersionTypes(rawRequest, actor, hash);
        ContractSheetBatchSaveRequest request = readBatchSaveRequest(rawRequest, actor, hash, clauseLedger);
        SubmittedEditableCellCounter.BatchCount submitted = SubmittedEditableCellCounter.contracts(rawRequest);
        return contractApplicationService.batchSave(new com.smartbusiness.platform.contract.application.ContractBatchSaveCommand(
                year, request.items(), readIdempotencyKey(idempotencyKey, actor, hash), new RequestHash(hash),
                submitted.editableCellCount(), clauseLedger), actor);
    }

    private void validateLedgerVersionTypes(JsonNode request, Actor actor, String hash) {
        for (JsonNode item : request.path("items")) {
            requireStringVersion(item, actor, hash);
            for (JsonNode line : item.path("executionLines")) requireStringVersion(line, actor, hash);
        }
    }

    private void requireStringVersion(JsonNode node, Actor actor, String hash) {
        if (node.hasNonNull("version") && (!node.path("version").isTextual()
                || !node.path("version").asText().matches("0|[1-9][0-9]{0,18}"))) {
            recordUnreadableWrite(actor, hash);
            throw new IllegalArgumentException("Contract ledger versions must be canonical integer strings");
        }
    }

    private ContractSheetBatchSaveRequest readBatchSaveRequest(
            JsonNode rawRequest, Actor actor, String requestHash, boolean clauseLedger) {
        try {
            if (clauseLedger) {
                return objectMapper.readerFor(ContractSheetBatchSaveRequest.class)
                        .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                        .readValue(rawRequest);
            }
            return objectMapper.treeToValue(rawRequest, ContractSheetBatchSaveRequest.class);
        } catch (IOException exception) {
            recordUnreadableWrite(actor, requestHash);
            throw new IllegalArgumentException("Contract batch-save request is invalid", exception);
        }
    }

    private IdempotencyKey readIdempotencyKey(String value, Actor actor, String requestHash) {
        try {
            return new IdempotencyKey(value);
        } catch (RuntimeException exception) {
            recordUnreadableWrite(actor, requestHash);
            throw exception;
        }
    }

    private void recordUnreadableWrite(Actor actor, String requestHash) {
        try {
            writeFailureAuditor.record("contract", actor.id(), "contract", "batch", "BATCH_SAVE", "WRITE_REJECTED", requestHash);
        } catch (RuntimeException auditException) {
            LOGGER.warn("Failed-write audit unavailable: entityType=contract errorCode=WRITE_REJECTED auditFailure={}",
                    auditException.getClass().getSimpleName());
        }
    }

    @PostMapping(path = "/filter-values", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ContractFilterValuesResponse filterValues(
            @PathVariable int year,
            @Valid @RequestBody ContractFilterValuesRequest request) {
        List<String> values = contractApplicationService.filterValues(year, request.toField(), request.toFilters());
        return new ContractFilterValuesResponse(request.field(), values);
    }

    public record ContractFilterValuesResponse(String field, List<String> values) {
        public ContractFilterValuesResponse {
            values = List.copyOf(values);
        }
    }
}

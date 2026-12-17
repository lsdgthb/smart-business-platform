package com.smartbusiness.platform.budget.api;

import java.io.IOException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.budget.application.BudgetApplicationService;
import com.smartbusiness.platform.budget.application.BudgetBatchSaveCommand;
import com.smartbusiness.platform.budget.application.BudgetBatchSaveResponse;
import com.smartbusiness.platform.budget.application.BudgetDetailApplicationService;
import com.smartbusiness.platform.budget.application.BudgetDetailBatchSaveCommand;
import com.smartbusiness.platform.budget.application.BudgetProjectPage;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.api.SubmittedEditableCellCounter;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.audit.WriteFailureAuditor;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** HTTP adapter for the closed budget project query and save operations. */
@RestController
@RequestMapping(path = "/api/v1/budget-years/{year}/projects", produces = MediaType.APPLICATION_JSON_VALUE)
public class BudgetProjectController {

    private static final Logger LOGGER = LoggerFactory.getLogger(BudgetProjectController.class);

    private final BudgetApplicationService budgetApplicationService;
    private final BudgetDetailApplicationService budgetDetailApplicationService;
    private final AuthorizationGuard authorizationGuard;
    private final WriteFailureAuditor writeFailureAuditor;
    private final ObjectMapper objectMapper;

    public BudgetProjectController(
            BudgetApplicationService budgetApplicationService,
            BudgetDetailApplicationService budgetDetailApplicationService,
            AuthorizationGuard authorizationGuard,
            WriteFailureAuditor writeFailureAuditor,
            ObjectMapper objectMapper) {
        this.budgetApplicationService = budgetApplicationService;
        this.budgetDetailApplicationService = budgetDetailApplicationService;
        this.authorizationGuard = authorizationGuard;
        this.writeFailureAuditor = writeFailureAuditor;
        this.objectMapper = objectMapper;
    }

    @PostMapping(path = "/query", consumes = MediaType.APPLICATION_JSON_VALUE)
    public BudgetProjectPage query(@PathVariable int year, @RequestBody(required = false) BudgetProjectQueryRequest request) {
        return budgetApplicationService.query(year, request == null ? 50 : request.effectiveLimit(),
                request == null ? null : request.cursor());
    }

    @PostMapping(path = "/batch-save", consumes = MediaType.APPLICATION_JSON_VALUE)
    public BudgetBatchSaveResponse batchSave(
            @PathVariable int year,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        Actor actor = new Actor(authorizationGuard.requireAuthenticated().userId().toString());
        String hash = AuditDigest.sha256(rawRequest.toString());
        BudgetProjectBatchSaveRequest request = readBatchSaveRequest(rawRequest, actor, hash);
        SubmittedEditableCellCounter.BatchCount submitted = SubmittedEditableCellCounter.budgetProjects(rawRequest);
        return budgetApplicationService.batchSave(new BudgetBatchSaveCommand(year, request.items(), readIdempotencyKey(idempotencyKey, actor, hash),
                new RequestHash(hash), submitted.editableCellCount()), actor);
    }

    @PostMapping(path = "/detail-batch-save", consumes = MediaType.APPLICATION_JSON_VALUE)
    public BudgetBatchSaveResponse detailBatchSave(
            @PathVariable int year,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        Actor actor = new Actor(authorizationGuard.requireAuthenticated().userId().toString());
        String hash = AuditDigest.sha256(rawRequest.toString());
        validateDetailVersionTypes(rawRequest, actor, hash);
        BudgetDetailProjectBatchSaveRequest request = readDetailBatchSaveRequest(rawRequest, actor, hash);
        SubmittedEditableCellCounter.BatchCount submitted = SubmittedEditableCellCounter.budgetDetailProjects(rawRequest);
        return budgetDetailApplicationService.batchSave(new BudgetDetailBatchSaveCommand(
                year, request.items(), readIdempotencyKey(idempotencyKey, actor, hash),
                new RequestHash(hash), submitted.editableCellCount()), actor);
    }

    private BudgetDetailProjectBatchSaveRequest readDetailBatchSaveRequest(
            JsonNode rawRequest, Actor actor, String requestHash) {
        try {
            return objectMapper.readerFor(BudgetDetailProjectBatchSaveRequest.class)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(rawRequest);
        } catch (IOException exception) {
            recordUnreadableWrite(actor, requestHash);
            throw new BusinessException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST");
        }
    }

    private void validateDetailVersionTypes(JsonNode request, Actor actor, String hash) {
        for (JsonNode item : request.path("items")) {
            requireStringVersion(item, actor, hash);
            for (JsonNode detail : item.path("contractDetails")) {
                requireStringVersion(detail, actor, hash);
            }
        }
    }

    private void requireStringVersion(JsonNode node, Actor actor, String hash) {
        if (node.hasNonNull("version") && (!node.path("version").isTextual()
                || !node.path("version").asText().matches("0|[1-9][0-9]{0,18}"))) {
            recordUnreadableWrite(actor, hash);
            throw new IllegalArgumentException("Budget detail versions must be canonical integer strings");
        }
    }

    private BudgetProjectBatchSaveRequest readBatchSaveRequest(JsonNode rawRequest, Actor actor, String requestHash) {
        try {
            return objectMapper.treeToValue(rawRequest, BudgetProjectBatchSaveRequest.class);
        } catch (JsonProcessingException exception) {
            recordUnreadableWrite(actor, requestHash);
            throw new IllegalArgumentException("Budget batch-save request is invalid", exception);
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
            writeFailureAuditor.record("budget", actor.id(), "budget_project", "batch", "BATCH_SAVE", "WRITE_REJECTED", requestHash);
        } catch (RuntimeException auditException) {
            LOGGER.warn("Failed-write audit unavailable: entityType=budget_project errorCode=WRITE_REJECTED auditFailure={}",
                    auditException.getClass().getSimpleName());
        }
    }
}

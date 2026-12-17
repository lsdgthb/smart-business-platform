package com.smartbusiness.platform.incident.api;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.audit.WriteFailureAuditor;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.incident.application.BusinessIncident;
import com.smartbusiness.platform.incident.application.IncidentApplicationService;
import com.smartbusiness.platform.incident.application.IncidentCommand;
import com.smartbusiness.platform.incident.application.IncidentPage;
import com.smartbusiness.platform.incident.application.IncidentWarningPage;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** HTTP adapter for incident list, detail, candidate and idempotent ledger writes. */
@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
public class BusinessIncidentController {

    private static final Logger LOGGER = LoggerFactory.getLogger(BusinessIncidentController.class);
    private final IncidentApplicationService incidentApplicationService;
    private final AuthorizationGuard authorizationGuard;
    private final WriteFailureAuditor writeFailureAuditor;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public BusinessIncidentController(
            IncidentApplicationService incidentApplicationService,
            AuthorizationGuard authorizationGuard,
            WriteFailureAuditor writeFailureAuditor,
            ObjectMapper objectMapper,
            Validator validator) {
        this.incidentApplicationService = incidentApplicationService;
        this.authorizationGuard = authorizationGuard;
        this.writeFailureAuditor = writeFailureAuditor;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @GetMapping("/incidents")
    public IncidentPage query(
            @RequestParam int year,
            @RequestParam(required = false) String statusCode,
            @RequestParam(required = false) String typeCode,
            @RequestParam(required = false) String severityCode,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return incidentApplicationService.query(year, statusCode, typeCode, severityCode, page, pageSize);
    }

    @GetMapping("/incident-warnings")
    public IncidentWarningPage queryWarnings(
            @RequestParam int year,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return incidentApplicationService.queryWarnings(year, page, pageSize);
    }

    @GetMapping("/incidents/{id}")
    public BusinessIncident get(@PathVariable UUID id) {
        return incidentApplicationService.get(id);
    }

    @GetMapping("/incident-years/{year}/contracts/options")
    public List<BusinessIncident.IncidentContractSummary> contractOptions(@PathVariable int year) {
        return incidentApplicationService.contractOptions(year);
    }

    @GetMapping("/incident-years/{year}/budget-projects/options")
    public List<BusinessIncident.IncidentBudgetProjectSummary> budgetProjectOptions(@PathVariable int year) {
        return incidentApplicationService.budgetProjectOptions(year);
    }

    @PostMapping(path = "/incidents", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public BusinessIncident create(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        return write(null, idempotencyKey, rawRequest, this::toCreateCommand);
    }

    @PutMapping(path = "/incidents/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public BusinessIncident update(
            @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        return write(id, idempotencyKey, rawRequest, this::toUpdateCommand);
    }

    private BusinessIncident write(
            UUID id,
            String idempotencyKey,
            JsonNode rawRequest,
            IncidentCommandReader commandReader) {
        Actor actor = new Actor(authorizationGuard.requireAuthenticated().userId().toString());
        String hash = AuditDigest.sha256(rawRequest.toString());
        try {
            IncidentCommand command = commandReader.read(rawRequest);
            IdempotencyKey key = new IdempotencyKey(idempotencyKey);
            RequestHash requestHash = new RequestHash(hash);
            return id == null
                    ? incidentApplicationService.create(command, actor, key, requestHash)
                    : incidentApplicationService.update(id, command, actor, key, requestHash);
        } catch (ConstraintViolationException exception) {
            recordUnreadableWrite(actor, id == null ? "create" : id.toString(), id == null ? "CREATED" : "UPDATED", hash);
            throw exception;
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            recordUnreadableWrite(actor, id == null ? "create" : id.toString(), id == null ? "CREATED" : "UPDATED", hash);
            throw new IllegalArgumentException("Incident request is invalid", exception);
        }
    }

    private IncidentCommand toCreateCommand(JsonNode rawRequest) throws JsonProcessingException {
        if (rawRequest.has("version")) {
            throw new IllegalArgumentException("Incident creation must not include version");
        }
        IncidentRequest request = objectMapper.treeToValue(rawRequest, IncidentRequest.class);
        validate(request);
        return request.toCommand();
    }

    private IncidentCommand toUpdateCommand(JsonNode rawRequest) throws JsonProcessingException {
        IncidentUpdateRequest request = objectMapper.treeToValue(rawRequest, IncidentUpdateRequest.class);
        validate(request);
        return request.toCommand();
    }

    private void validate(Object request) {
        var violations = validator.validate(request);
        if (!violations.isEmpty()) throw new ConstraintViolationException(violations);
    }

    @FunctionalInterface
    private interface IncidentCommandReader {
        IncidentCommand read(JsonNode rawRequest) throws JsonProcessingException;
    }

    private void recordUnreadableWrite(Actor actor, String id, String action, String hash) {
        try {
            writeFailureAuditor.record("business-incident", actor.id(), "business_incident", id, action, "WRITE_REJECTED", hash);
        } catch (RuntimeException exception) {
            LOGGER.warn("Failed-write audit unavailable: entityType=business_incident auditFailure={}", exception.getClass().getSimpleName());
        }
    }
}

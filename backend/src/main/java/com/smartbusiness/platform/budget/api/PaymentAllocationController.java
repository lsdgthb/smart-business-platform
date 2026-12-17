package com.smartbusiness.platform.budget.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.audit.WriteFailureAuditor;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.contract.application.PaymentAllocationCommand;
import com.smartbusiness.platform.contract.application.PaymentAllocationResponse;
import com.smartbusiness.platform.contract.application.PaymentAllocationService;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** HTTP adapter for replay-safe allocation mutations. */
@RestController
@RequestMapping(path = "/api/v1/budget-years/{year}/payment-allocations", produces = MediaType.APPLICATION_JSON_VALUE)
public class PaymentAllocationController {

    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentAllocationController.class);

    private final PaymentAllocationService paymentAllocationService;
    private final AuthorizationGuard authorizationGuard;
    private final WriteFailureAuditor writeFailureAuditor;
    private final ObjectMapper objectMapper;

    public PaymentAllocationController(
            PaymentAllocationService paymentAllocationService,
            AuthorizationGuard authorizationGuard,
            WriteFailureAuditor writeFailureAuditor,
            ObjectMapper objectMapper) {
        this.paymentAllocationService = paymentAllocationService;
        this.authorizationGuard = authorizationGuard;
        this.writeFailureAuditor = writeFailureAuditor;
        this.objectMapper = objectMapper;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public PaymentAllocationResponse allocate(
            @PathVariable int year,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        Actor actor = new Actor(authorizationGuard.requireAuthenticated().userId().toString());
        String hash = AuditDigest.sha256(rawRequest.toString());
        PaymentAllocationCommand request = readAllocationRequest(rawRequest, actor, hash);
        return paymentAllocationService.allocate(year, request, actor, readIdempotencyKey(idempotencyKey, actor, hash), new RequestHash(hash));
    }

    private PaymentAllocationCommand readAllocationRequest(JsonNode rawRequest, Actor actor, String requestHash) {
        try {
            return objectMapper.treeToValue(rawRequest, PaymentAllocationCommand.class);
        } catch (JsonProcessingException exception) {
            recordUnreadableWrite(actor, requestHash);
            throw new IllegalArgumentException("Payment allocation request is invalid", exception);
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
            writeFailureAuditor.record("payment-allocation", actor.id(), "contract_payment_allocation", "allocation",
                    "ALLOCATE", "WRITE_REJECTED", requestHash);
        } catch (RuntimeException auditException) {
            LOGGER.warn("Failed-write audit unavailable: entityType=contract_payment_allocation errorCode=WRITE_REJECTED auditFailure={}",
                    auditException.getClass().getSimpleName());
        }
    }
}

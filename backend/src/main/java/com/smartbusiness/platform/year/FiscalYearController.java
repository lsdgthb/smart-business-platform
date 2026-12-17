package com.smartbusiness.platform.year;

import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** HTTP boundary for the globally scoped, permission-guarded fiscal-year lifecycle. */
@RestController
@RequestMapping("/api/v1")
public final class FiscalYearController {

    private final FiscalYearService fiscalYearService;
    private final AuthorizationGuard authorizationGuard;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public FiscalYearController(
            FiscalYearService fiscalYearService,
            AuthorizationGuard authorizationGuard,
            ObjectMapper objectMapper,
            Validator validator) {
        this.fiscalYearService = fiscalYearService;
        this.authorizationGuard = authorizationGuard;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @GetMapping("/fiscal-years")
    public List<FiscalYearResponse> list() {
        return fiscalYearService.list().stream().map(FiscalYearResponse::from).toList();
    }

    @PostMapping("/admin/fiscal-years")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.CREATED)
    public FiscalYearResponse create(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        CreateFiscalYearRequest request = read(rawRequest, CreateFiscalYearRequest.class);
        return FiscalYearResponse.from(fiscalYearService.create(request.year(), actor(), key(idempotencyKey), hash(rawRequest)));
    }

    @PostMapping("/admin/fiscal-years/{year}/close")
    public FiscalYearResponse close(
            @PathVariable @Min(1000) @Max(9999) int year,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        VersionRequest request = read(rawRequest, VersionRequest.class);
        return FiscalYearResponse.from(fiscalYearService.close(year, request.versionAsLong(), actor(), key(idempotencyKey), hash(rawRequest)));
    }

    @PostMapping("/admin/fiscal-years/{year}/reopen")
    public FiscalYearResponse reopen(
            @PathVariable @Min(1000) @Max(9999) int year,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        VersionRequest request = read(rawRequest, VersionRequest.class);
        return FiscalYearResponse.from(fiscalYearService.reopen(year, request.versionAsLong(), actor(), key(idempotencyKey), hash(rawRequest)));
    }

    private Actor actor() {
        return new Actor(authorizationGuard.requireAuthenticated().userId().toString());
    }

    private static IdempotencyKey key(String value) {
        return new IdempotencyKey(value);
    }

    private static RequestHash hash(JsonNode rawRequest) {
        return new RequestHash(AuditDigest.sha256(rawRequest.toString()));
    }

    private <T> T read(JsonNode rawRequest, Class<T> type) {
        try {
            T request = objectMapper.treeToValue(rawRequest, type);
            var violations = validator.validate(request);
            if (!violations.isEmpty()) throw new ConstraintViolationException(violations);
            return request;
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Fiscal-year request is invalid", exception);
        }
    }

    public record CreateFiscalYearRequest(@NotNull @Min(1000) @Max(9999) Integer year) {
    }

    public record VersionRequest(@NotNull @Pattern(regexp = "0|[1-9][0-9]{0,17}") String version) {
        long versionAsLong() {
            return Long.parseLong(version);
        }
    }

    public record FiscalYearResponse(int year, FiscalYearStatus status, String version) {
        static FiscalYearResponse from(FiscalYear fiscalYear) {
            return new FiscalYearResponse(fiscalYear.year(), fiscalYear.status(), Long.toString(fiscalYear.version()));
        }
    }
}

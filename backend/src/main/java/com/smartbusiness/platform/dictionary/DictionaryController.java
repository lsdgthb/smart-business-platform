package com.smartbusiness.platform.dictionary;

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
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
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

/** Candidate and history reads are separate so retired labels cannot become new selections. */
@RestController
@RequestMapping("/api/v1")
public final class DictionaryController {

    private static final String MACHINE_CODE = "[A-Z][A-Z0-9_]{0,63}";

    private final DictionaryResolver dictionaryResolver;
    private final DictionaryAdminService dictionaryAdminService;
    private final AuthorizationGuard authorizationGuard;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public DictionaryController(
            DictionaryResolver dictionaryResolver,
            DictionaryAdminService dictionaryAdminService,
            AuthorizationGuard authorizationGuard,
            ObjectMapper objectMapper,
            Validator validator) {
        this.dictionaryResolver = dictionaryResolver;
        this.dictionaryAdminService = dictionaryAdminService;
        this.authorizationGuard = authorizationGuard;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @GetMapping("/dictionaries/{type}/candidates")
    public List<DictionaryItemResponse> candidates(
            @PathVariable @Pattern(regexp = MACHINE_CODE) String type,
            @RequestParam @Min(1000) @Max(9999) int year,
            @RequestParam(required = false) @Pattern(regexp = MACHINE_CODE) String parentCode) {
        return dictionaryResolver.activeCandidates(type, year, parentCode).stream().map(DictionaryItemResponse::from).toList();
    }

    @GetMapping("/dictionaries/{type}/items/{code}/history")
    public DictionaryItemResponse history(
            @PathVariable @Pattern(regexp = MACHINE_CODE) String type,
            @PathVariable @Pattern(regexp = MACHINE_CODE) String code) {
        return DictionaryItemResponse.from(dictionaryResolver.resolveHistorical(code, type));
    }

    @GetMapping("/admin/dictionaries/{type}/items")
    public List<DictionaryItemResponse> listForManagement(@PathVariable @Pattern(regexp = MACHINE_CODE) String type) {
        return dictionaryAdminService.listForManagement(type).stream().map(DictionaryItemResponse::from).toList();
    }

    @PostMapping("/admin/dictionaries/{type}/items")
    @ResponseStatus(HttpStatus.CREATED)
    public DictionaryItemResponse create(
            @PathVariable @Pattern(regexp = MACHINE_CODE) String type,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        CreateDictionaryItemRequest request = read(rawRequest, CreateDictionaryItemRequest.class);
        return DictionaryItemResponse.from(dictionaryAdminService.create(type, new DictionaryAdminService.CreateDictionaryItem(
                request.code(), request.labelRaw(), request.parentCode(), request.effectiveFromYear(),
                request.effectiveToYear(), request.sortOrder()), actor(), key(idempotencyKey), hash(rawRequest)));
    }

    @PutMapping("/admin/dictionaries/{type}/items/{code}/label")
    public DictionaryItemResponse updateLabel(
            @PathVariable @Pattern(regexp = MACHINE_CODE) String type,
            @PathVariable @Pattern(regexp = MACHINE_CODE) String code,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        UpdateDictionaryLabelRequest request = read(rawRequest, UpdateDictionaryLabelRequest.class);
        return DictionaryItemResponse.from(dictionaryAdminService.updateLabel(
                type, code, request.labelRaw(), request.versionAsLong(), actor(), key(idempotencyKey), hash(rawRequest)));
    }

    @PostMapping("/admin/dictionaries/{type}/items/{code}/deactivate")
    public DictionaryItemResponse deactivate(
            @PathVariable @Pattern(regexp = MACHINE_CODE) String type,
            @PathVariable @Pattern(regexp = MACHINE_CODE) String code,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody JsonNode rawRequest) {
        VersionRequest request = read(rawRequest, VersionRequest.class);
        return DictionaryItemResponse.from(dictionaryAdminService.deactivate(
                type, code, request.versionAsLong(), actor(), key(idempotencyKey), hash(rawRequest)));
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
            throw new IllegalArgumentException("Dictionary request is invalid", exception);
        }
    }

    public record CreateDictionaryItemRequest(
            @NotBlank @Pattern(regexp = MACHINE_CODE) String code,
            @NotBlank @Size(max = 255) String labelRaw,
            @Pattern(regexp = MACHINE_CODE) String parentCode,
            @NotNull @Min(1000) @Max(9999) Integer effectiveFromYear,
            @Min(1000) @Max(9999) Integer effectiveToYear,
            @NotNull @Min(-1000000) @Max(1000000) Integer sortOrder) {
    }

    public record UpdateDictionaryLabelRequest(
            @NotBlank @Size(max = 255) String labelRaw,
            @NotNull @Pattern(regexp = "0|[1-9][0-9]{0,17}") String version) {
        long versionAsLong() {
            return Long.parseLong(version);
        }
    }

    public record VersionRequest(@NotNull @Pattern(regexp = "0|[1-9][0-9]{0,17}") String version) {
        long versionAsLong() {
            return Long.parseLong(version);
        }
    }

    public record DictionaryItemResponse(
            String typeCode,
            String code,
            String labelRaw,
            String parentCode,
            int effectiveFromYear,
            Integer effectiveToYear,
            boolean active,
            int sortOrder,
            String version) {
        static DictionaryItemResponse from(DictionaryItem item) {
            return new DictionaryItemResponse(
                    item.typeCode(), item.code(), item.labelRaw(), item.parentCode(), item.effectiveFromYear(),
                    item.effectiveToYear(), item.active(), item.sortOrder(), Long.toString(item.version()));
        }
    }
}

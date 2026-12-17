package com.smartbusiness.platform.dictionary;

import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.common.audit.AuditCommand;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.audit.AuditWriter;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.IdempotencyService;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.common.idempotency.Route;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.year.FiscalYearService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Server-side-only mutations for controlled dictionary values. */
@Service
public class DictionaryAdminService {

    public static final String DICTIONARY_MANAGE = "DICTIONARY_MANAGE";
    private static final Set<String> READ_ONLY_TYPES = Set.of("BUDGET_CATEGORY", "BUDGET_IT_CATEGORY");

    private final JdbcTemplate jdbcTemplate;
    private final DictionaryResolver dictionaryResolver;
    private final FiscalYearService fiscalYearService;
    private final AuthorizationGuard authorizationGuard;
    private final AuditWriter auditWriter;
    private final ObjectMapper objectMapper;
    private final IdempotencyService idempotencyService;

    public DictionaryAdminService(
            JdbcTemplate jdbcTemplate,
            DictionaryResolver dictionaryResolver,
            FiscalYearService fiscalYearService,
            AuthorizationGuard authorizationGuard,
            AuditWriter auditWriter,
            ObjectMapper objectMapper,
            IdempotencyService idempotencyService) {
        this.jdbcTemplate = jdbcTemplate;
        this.dictionaryResolver = dictionaryResolver;
        this.fiscalYearService = fiscalYearService;
        this.authorizationGuard = authorizationGuard;
        this.auditWriter = auditWriter;
        this.objectMapper = objectMapper;
        this.idempotencyService = idempotencyService;
    }

    public List<DictionaryItem> listForManagement(String type) {
        authorizationGuard.requirePermission(DICTIONARY_MANAGE);
        return dictionaryResolver.allItems(type);
    }

    @Transactional
    public DictionaryItem create(
            String type,
            CreateDictionaryItem command,
            Actor actor,
            IdempotencyKey idempotencyKey,
            RequestHash requestHash) {
        DictionaryReference reference = new DictionaryReference(type, command.code(), command.effectiveFromYear());
        validateLabel(command.labelRaw());
        validateRange(command.effectiveFromYear(), command.effectiveToYear());
        IamPrincipal principal = authorizationGuard.requirePlatformAdministrationWrite(DICTIONARY_MANAGE);
        requireActor(principal, actor);
        requireMutable(type);
        return idempotencyService.execute(actor, createRoute(reference.typeCode()), idempotencyKey, requestHash, DictionaryItem.class,
                () -> createOne(reference, command, principal));
    }

    private static void requireMutable(String type) {
        if (READ_ONLY_TYPES.contains(type)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DICTIONARY_TYPE_READ_ONLY");
        }
    }

    @Transactional
    public DictionaryItem updateLabel(
            String type,
            String code,
            String labelRaw,
            long expectedVersion,
            Actor actor,
            IdempotencyKey idempotencyKey,
            RequestHash requestHash) {
        DictionaryReference.requireCode(type, "type");
        DictionaryReference.requireCode(code, "code");
        validateLabel(labelRaw);
        IamPrincipal principal = authorizationGuard.requirePlatformAdministrationWrite(DICTIONARY_MANAGE);
        requireActor(principal, actor);
        requireMutable(type);
        return idempotencyService.execute(actor, labelRoute(type, code), idempotencyKey, requestHash, DictionaryItem.class,
                () -> updateLabelOne(type, code, labelRaw, expectedVersion, principal));
    }

    @Transactional
    public DictionaryItem deactivate(
            String type,
            String code,
            long expectedVersion,
            Actor actor,
            IdempotencyKey idempotencyKey,
            RequestHash requestHash) {
        DictionaryReference.requireCode(type, "type");
        DictionaryReference.requireCode(code, "code");
        IamPrincipal principal = authorizationGuard.requirePlatformAdministrationWrite(DICTIONARY_MANAGE);
        requireActor(principal, actor);
        requireMutable(type);
        return idempotencyService.execute(actor, deactivateRoute(type, code), idempotencyKey, requestHash, DictionaryItem.class,
                () -> deactivateOne(type, code, expectedVersion, principal));
    }

    private DictionaryItem createOne(DictionaryReference reference, CreateDictionaryItem command, IamPrincipal principal) {
        fiscalYearService.assertWritableRange(command.effectiveFromYear(), command.effectiveToYear());
        dictionaryResolver.requireActiveType(reference.typeCode());
        if (command.parentCode() != null) {
            dictionaryResolver.requireActive(command.parentCode(), reference.typeCode(), command.effectiveFromYear());
            if (command.effectiveToYear() != null) {
                dictionaryResolver.requireActive(command.parentCode(), reference.typeCode(), command.effectiveToYear());
            }
        }
        if (exists(reference.typeCode(), reference.code())) throw new BusinessException(HttpStatus.CONFLICT, "DICTIONARY_ITEM_EXISTS");
        jdbcTemplate.update("""
                INSERT INTO dict_item (
                    type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
                    active, sort_order, version, created_at, created_by, updated_at, updated_by
                ) VALUES (?, ?, ?, ?, ?, ?, TRUE, ?, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                """, reference.typeCode(), reference.code(), command.labelRaw(), command.parentCode(),
                command.effectiveFromYear(), command.effectiveToYear(), command.sortOrder(),
                principal.userId().toString(), principal.userId().toString());
        DictionaryItem created = dictionaryResolver.resolveHistorical(reference.code(), reference.typeCode());
        audit(principal, null, created, "CREATED");
        return created;
    }

    private DictionaryItem updateLabelOne(String type, String code, String labelRaw, long expectedVersion, IamPrincipal principal) {
        DictionaryItem before = dictionaryResolver.resolveHistorical(code, type);
        fiscalYearService.assertWritableRange(before.effectiveFromYear(), before.effectiveToYear());
        updateOne("""
                UPDATE dict_item
                SET label_raw = ?, version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = ?
                WHERE type_code = ? AND code = ? AND version = ?
                """, labelRaw, principal.userId().toString(), type, code, expectedVersion);
        DictionaryItem updated = dictionaryResolver.resolveHistorical(code, type);
        audit(principal, before, updated, "LABEL_UPDATED");
        return updated;
    }

    private DictionaryItem deactivateOne(String type, String code, long expectedVersion, IamPrincipal principal) {
        DictionaryItem before = dictionaryResolver.resolveHistorical(code, type);
        fiscalYearService.assertWritableRange(before.effectiveFromYear(), before.effectiveToYear());
        updateOne("""
                UPDATE dict_item
                SET active = FALSE, version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = ?
                WHERE type_code = ? AND code = ? AND version = ?
                """, principal.userId().toString(), type, code, expectedVersion);
        DictionaryItem updated = dictionaryResolver.resolveHistorical(code, type);
        audit(principal, before, updated, "DEACTIVATED");
        return updated;
    }

    private static Route createRoute(String type) {
        return new Route("/api/v1/admin/dictionaries/" + type + "/items");
    }

    private static Route labelRoute(String type, String code) {
        return new Route("/api/v1/admin/dictionaries/" + type + "/items/" + code + "/label");
    }

    private static Route deactivateRoute(String type, String code) {
        return new Route("/api/v1/admin/dictionaries/" + type + "/items/" + code + "/deactivate");
    }

    private static void requireActor(IamPrincipal principal, Actor actor) {
        if (!principal.userId().toString().equals(actor.id())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "ACTOR_MISMATCH");
        }
    }

    private boolean exists(String type, String code) {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM dict_item WHERE type_code = ? AND code = ?",
                Integer.class, type, code);
        return count != null && count > 0;
    }

    private void updateOne(String sql, Object... parameters) {
        if (jdbcTemplate.update(sql, parameters) != 1) {
            throw new OptimisticLockingFailureException("Dictionary item changed by another request");
        }
    }

    private void validateLabel(String labelRaw) {
        if (labelRaw == null || labelRaw.isBlank() || labelRaw.length() > 255) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DICTIONARY_ITEM_INVALID");
        }
    }

    private void validateRange(int fromYear, Integer toYear) {
        DictionaryReference.requireYear(fromYear);
        if (toYear != null && (toYear < fromYear || toYear > 9999)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DICTIONARY_ITEM_INVALID");
        }
    }

    private void audit(IamPrincipal principal, DictionaryItem before, DictionaryItem after, String action) {
        String beforeText = before == null ? "" : before.typeCode() + ":" + before.code() + ":" + before.version();
        String afterText = after.typeCode() + ":" + after.code() + ":" + after.version();
        auditWriter.record(new AuditCommand(
                requestId(),
                principal.userId().toString(),
                "dictionary-item",
                after.typeCode() + ":" + after.code(),
                action,
                "SUCCESS",
                before == null ? null : objectMapper.valueToTree(before),
                objectMapper.valueToTree(after),
                objectMapper.createObjectNode(),
                AuditDigest.sha256(beforeText),
                AuditDigest.sha256(afterText)));
    }

    private String requestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
            if (value instanceof String id) {
                return id;
            }
        }
        return "dictionary";
    }

    public record CreateDictionaryItem(
            String code,
            String labelRaw,
            String parentCode,
            int effectiveFromYear,
            Integer effectiveToYear,
            int sortOrder) {
    }
}

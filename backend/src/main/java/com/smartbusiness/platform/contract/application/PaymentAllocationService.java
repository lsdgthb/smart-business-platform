package com.smartbusiness.platform.contract.application;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.budget.application.BudgetApplicationService;
import com.smartbusiness.platform.budget.infrastructure.BudgetMapper;
import com.smartbusiness.platform.budget.infrastructure.PaymentAllocationTargetQueryParameters;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.common.audit.AuditCommand;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.audit.AuditWriter;
import com.smartbusiness.platform.common.audit.WriteFailureAuditor;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyService;
import com.smartbusiness.platform.common.idempotency.Route;
import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.authorization.DataScopeResource;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.year.FiscalYearService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Serializes allocation consumption by locking the paid execution line before its active allocations.
 * It never persists copied payment status, date, or amount on a budget table.
 */
@Service
public class PaymentAllocationService {

    private static final Route ALLOCATION_ROUTE = new Route("/api/v1/budget-years/{year}/payment-allocations");
    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentAllocationService.class);

    private final PaymentAllocationSource paymentAllocationSource;
    private final BudgetMapper budgetMapper;
    private final FiscalYearService fiscalYearService;
    private final AuthorizationGuard authorizationGuard;
    private final IdempotencyService idempotencyService;
    private final AuditWriter auditWriter;
    private final WriteFailureAuditor writeFailureAuditor;
    private final ObjectMapper objectMapper;

    public PaymentAllocationService(
            PaymentAllocationSource paymentAllocationSource,
            BudgetMapper budgetMapper,
            FiscalYearService fiscalYearService,
            AuthorizationGuard authorizationGuard,
            IdempotencyService idempotencyService,
            AuditWriter auditWriter,
            WriteFailureAuditor writeFailureAuditor,
            ObjectMapper objectMapper) {
        this.paymentAllocationSource = paymentAllocationSource;
        this.budgetMapper = budgetMapper;
        this.fiscalYearService = fiscalYearService;
        this.authorizationGuard = authorizationGuard;
        this.idempotencyService = idempotencyService;
        this.auditWriter = auditWriter;
        this.writeFailureAuditor = writeFailureAuditor;
        this.objectMapper = objectMapper;
    }

    /** Returns one source balance while withholding target labels outside the current data scope. */
    @Transactional(readOnly = true)
    public PaymentAllocationSourceView sourceView(int contractYear, UUID executionLineId) {
        IamPrincipal principal = requireAllocationReadPermissions();
        PaymentAllocationSource.PaidExecutionLineView source =
                paymentAllocationSource.findPaidExecutionLineForAllocation(contractYear, executionLineId);
        List<Map<String, Object>> rows = budgetMapper.selectAllocationViewsByExecutionLineId(executionLineId.toString());
        long allocated = activeTotal(rows);
        if (allocated > source.paymentAmountCents().value()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT");
        }
        List<PaymentAllocationItem> visible = rows.stream()
                .filter(row -> principal.dataScope().allows(resource(row)))
                .map(this::toAllocationItem)
                .toList();
        return new PaymentAllocationSourceView(
                source.year(), source.contractId(), source.contractNumber(), source.contractName(),
                source.executionLineId(), source.actualPaymentDate(), source.paymentAmountCents(), source.version(),
                MoneyCents.of(allocated), MoneyCents.of(source.paymentAmountCents().value() - allocated),
                visible.size() != rows.size(), visible);
    }

    /** Finds active PAID DETAIL targets for the same contract, including targets in another budget year. */
    @Transactional(readOnly = true)
    public PaymentAllocationTargetPage targetOptions(
            int contractYear,
            UUID executionLineId,
            String rawQuery,
            String encodedCursor,
            int requestedLimit) {
        IamPrincipal principal = requireAllocationReadPermissions();
        if (requestedLimit < 1 || requestedLimit > 100) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_TARGET_QUERY_NOT_ALLOWED");
        }
        String query = normalizeTargetQuery(rawQuery);
        PaymentAllocationSource.PaidExecutionLineView source =
                paymentAllocationSource.findPaidExecutionLineForAllocation(contractYear, executionLineId);
        String fingerprint = targetQueryFingerprint(contractYear, executionLineId, query, principal);
        TargetCursor cursor = decodeTargetCursor(encodedCursor, fingerprint);
        List<Map<String, Object>> rows = budgetMapper.selectVisibleAllocationTargets(
                PaymentAllocationTargetQueryParameters.of(
                        contractYear, source.contractId().toString(), query, requestedLimit + 1,
                        cursor == null ? null : cursor.projectName(),
                        cursor == null ? null : cursor.detailId(), principal.dataScope()));
        boolean hasNext = rows.size() > requestedLimit;
        List<Map<String, Object>> pageRows = hasNext ? rows.subList(0, requestedLimit) : rows;
        String nextCursor = hasNext ? encodeTargetCursor(pageRows.getLast(), fingerprint) : null;
        return new PaymentAllocationTargetPage(
                pageRows.stream().map(this::toTargetOption).toList(),
                new PaymentAllocationTargetPage.Page(requestedLimit, hasNext, nextCursor));
    }

    /** Returns allocations received by one DETAIL target without treating a partial source list as the total. */
    @Transactional(readOnly = true)
    public PaymentAllocationTargetView targetView(int budgetYear, UUID detailId) {
        IamPrincipal principal = requireAllocationReadPermissions();
        Map<String, Object> target = authorizedTarget(budgetYear, detailId, principal, false);
        List<Map<String, Object>> rows = budgetMapper.selectAllocationViewsByContractDetail(
                budgetYear, detailId.toString());
        long received = activeTotal(rows);
        List<PaymentAllocationTargetView.Item> visible = rows.stream()
                .filter(row -> principal.dataScope().allows(resource(row, "source_")))
                .map(this::toTargetAllocationItem)
                .toList();
        return new PaymentAllocationTargetView(
                intValue(target, "budget_fiscal_year"),
                uuidValue(target, "id"),
                uuidValue(target, "budget_project_id"),
                stringValue(target, "project_name"),
                intValue(target, "contract_fiscal_year"),
                uuidValue(target, "contract_id"),
                stringValue(target, "contract_number_raw"),
                stringValue(target, "contract_name"),
                stringValue(target, "payment_status_code"),
                localDate(target, "payment_date"),
                MoneyCents.of(longValue(target, "payment_amount_cents")),
                MoneyCents.of(received),
                visible.size() != rows.size(),
                visible);
    }

    /** Lists active authoritative PAID rows for the target's actual contract. */
    @Transactional(readOnly = true)
    public PaymentAllocationSourcePage sourceOptions(
            int budgetYear,
            UUID detailId,
            String encodedCursor,
            int requestedLimit) {
        IamPrincipal principal = requireAllocationReadPermissions();
        if (requestedLimit < 1 || requestedLimit > 100) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_SOURCE_QUERY_NOT_ALLOWED");
        }
        Map<String, Object> target = authorizedTarget(budgetYear, detailId, principal, true);
        String fingerprint = sourceQueryFingerprint(budgetYear, detailId, principal);
        SourceCursor cursor = decodeSourceCursor(encodedCursor, fingerprint);
        List<PaymentAllocationSource.PaidExecutionLineOption> rows = paymentAllocationSource.findPaidExecutionLineOptions(
                intValue(target, "contract_fiscal_year"), uuidValue(target, "contract_id"),
                cursor == null ? null : cursor.actualPaymentDate(),
                cursor == null ? null : cursor.executionLineId(), requestedLimit + 1);
        boolean hasNext = rows.size() > requestedLimit;
        List<PaymentAllocationSource.PaidExecutionLineOption> pageRows = hasNext
                ? rows.subList(0, requestedLimit) : rows;
        String nextCursor = hasNext ? encodeSourceCursor(pageRows.getLast(), fingerprint) : null;
        return new PaymentAllocationSourcePage(
                pageRows.stream().map(this::toSourceOption).toList(),
                new PaymentAllocationSourcePage.Page(requestedLimit, hasNext, nextCursor));
    }

    /** Performs a replay-safe allocation mutation as the currently authenticated actor only. */
    @Transactional
    public PaymentAllocationResponse allocate(
            int year,
            PaymentAllocationCommand command,
            Actor actor,
            com.smartbusiness.platform.common.idempotency.IdempotencyKey idempotencyKey,
            com.smartbusiness.platform.common.idempotency.RequestHash requestHash) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        try {
            if (!principal.userId().toString().equals(actor.id())) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "ACTOR_MISMATCH");
            }
            return idempotencyService.execute(actor, ALLOCATION_ROUTE, idempotencyKey, requestHash,
                    new TypeReference<PaymentAllocationResponse>() { }, () -> allocateOnce(year, command, principal));
        } catch (RuntimeException exception) {
            auditFailure(principal, command, requestHash.value(), exception);
            throw exception;
        }
    }

    private PaymentAllocationResponse allocateOnce(int year, PaymentAllocationCommand command, IamPrincipal principal) {
        fiscalYearService.assertWritable(year);
        // Discover the target identity without holding a budget lock, then acquire the shared global order.
        AllocationTarget expectedTarget = findTarget(year, command);
        authorizationGuard.requireWrite(BudgetApplicationService.BUDGET_EDIT, expectedTarget.resource());

        // Contract root -> payment row -> source allocations -> budget project/detail.
        PaymentAllocationSource.PaidExecutionLine line = paymentAllocationSource.lockPaidExecutionLineForAllocation(
                expectedTarget.contractYear(), command.executionLineId());
        List<Map<String, Object>> lockedAllocations = budgetMapper.lockAllocationsByExecutionLineId(line.executionLineId().toString());
        AllocationTarget lockedTarget = lockTarget(year, command);
        authorizationGuard.requireScope(lockedTarget.resource());
        if (!line.contractId().equals(lockedTarget.contractId())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_CONTRACT_MISMATCH");
        }
        Map<String, Object> existing = existingAllocation(command, lockedAllocations, year);
        long currentTotal = activeTotal(lockedAllocations);
        long nextTotal = nextTotal(currentTotal, existing, command);
        if (nextTotal > line.paymentAmountCents().value()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT");
        }

        PaymentAllocationResponse result;
        if (existing == null) {
            UUID id = UUID.randomUUID();
            budgetMapper.insertAllocation(allocationValues(year, command, principal, id.toString()));
            result = response(id, 0, command, line, nextTotal);
            audit(principal, null, result, "CREATED");
        } else {
            if (longValue(existing, "version") != command.version()) {
                throw new OptimisticLockingFailureException("Payment allocation version does not match");
            }
            Map<String, Object> values = allocationValues(year, command, principal, command.id().toString());
            values.put("expectedVersion", command.version());
            if (budgetMapper.updateAllocation(values) != 1) {
                throw new OptimisticLockingFailureException("Payment allocation changed while saving");
            }
            result = response(command.id(), command.version() + 1, command, line, nextTotal);
            audit(principal, existing, result, command.isActive() ? "UPDATED" : "RETIRED");
        }
        return result;
    }

    private Map<String, Object> existingAllocation(
            PaymentAllocationCommand command,
            List<Map<String, Object>> lockedAllocations,
            int year) {
        if (command.id() == null) return null;
        Map<String, Object> existing = lockedAllocations.stream()
                .filter(row -> command.id().toString().equals(stringValue(row, "id")))
                .findFirst()
                .orElseThrow(() -> new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_NOT_FOUND"));
        if (intValue(existing, "fiscal_year") != year
                || !command.targetModel().name().equals(stringValue(existing, "target_model"))
                || !sameTarget(command, existing)
                || !command.executionLineId().toString().equals(stringValue(existing, "execution_line_id"))) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_IMMUTABLE_LINK");
        }
        return existing;
    }

    private boolean sameTarget(PaymentAllocationCommand command, Map<String, Object> existing) {
        return switch (command.targetModel()) {
            case LEGACY_MONTHLY -> command.monthlyDetailId().toString()
                    .equals(stringValue(existing, "budget_monthly_detail_id"));
            case CONTRACT_DETAIL -> command.budgetContractDetailId().toString()
                    .equals(stringValue(existing, "budget_contract_detail_id"));
        };
    }

    private AllocationTarget lockTarget(int year, PaymentAllocationCommand command) {
        if (command.targetModel() == PaymentAllocationTargetModel.LEGACY_MONTHLY) {
            Map<String, Object> row = budgetMapper.lockMonthlyDetailWithProject(year, command.monthlyDetailId().toString());
            return legacyTarget(row);
        }
        Map<String, Object> row = budgetMapper.lockContractDetailWithProject(
                year, command.budgetContractDetailId().toString());
        return detailTarget(row);
    }

    private AllocationTarget findTarget(int year, PaymentAllocationCommand command) {
        if (command.targetModel() == PaymentAllocationTargetModel.LEGACY_MONTHLY) {
            return legacyTarget(budgetMapper.findMonthlyDetailWithProject(
                    year, command.monthlyDetailId().toString()));
        }
        return detailTarget(budgetMapper.findContractDetailWithProject(
                year, command.budgetContractDetailId().toString()));
    }

    private AllocationTarget legacyTarget(Map<String, Object> row) {
        if (row == null || !boolValue(row, "detail_active") || !boolValue(row, "project_active")) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_MONTHLY_DETAIL_UNAVAILABLE");
        }
        return new AllocationTarget(intValue(row, "fiscal_year"), uuidValue(row, "contract_id"), resource(row));
    }

    private AllocationTarget detailTarget(Map<String, Object> row) {
        if (row == null || !boolValue(row, "detail_active") || !boolValue(row, "project_active")
                || !"DETAIL".equals(stringValue(row, "model_version"))) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_CONTRACT_DETAIL_UNAVAILABLE");
        }
        if (!"PAID".equals(stringValue(row, "payment_status_code"))) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_TARGET_NOT_PAID");
        }
        return new AllocationTarget(intValue(row, "contract_fiscal_year"), uuidValue(row, "contract_id"), resource(row));
    }

    private PaymentAllocationResponse response(
            UUID id,
            long version,
            PaymentAllocationCommand command,
            PaymentAllocationSource.PaidExecutionLine line,
            long nextTotal) {
        return new PaymentAllocationResponse(
                id,
                version,
                command.targetModel(),
                command.monthlyDetailId(),
                command.budgetContractDetailId(),
                command.executionLineId(),
                command.isActive(),
                command.allocationAmountCents(),
                line.paymentAmountCents(),
                MoneyCents.of(nextTotal),
                MoneyCents.of(line.paymentAmountCents().value() - nextTotal));
    }

    private long nextTotal(long currentTotal, Map<String, Object> existing, PaymentAllocationCommand command) {
        try {
            long withoutExisting = existing != null && boolValue(existing, "active")
                    ? Math.subtractExact(currentTotal, longValue(existing, "allocation_amount_cents")) : currentTotal;
            return command.isActive() ? Math.addExact(withoutExisting, command.allocationAmountCents().value()) : withoutExisting;
        } catch (ArithmeticException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT");
        }
    }

    private long activeTotal(List<Map<String, Object>> allocations) {
        try {
            long total = 0;
            for (Map<String, Object> allocation : allocations) {
                if (boolValue(allocation, "active")) {
                    total = Math.addExact(total, longValue(allocation, "allocation_amount_cents"));
                }
            }
            return total;
        } catch (ArithmeticException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT");
        }
    }

    private IamPrincipal requireAllocationReadPermissions() {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizationGuard.requirePermission(ContractApplicationService.CONTRACT_VIEW);
        authorizationGuard.requirePermission(BudgetApplicationService.BUDGET_VIEW);
        return principal;
    }

    private PaymentAllocationItem toAllocationItem(Map<String, Object> row) {
        return new PaymentAllocationItem(
                uuidValue(row, "id"),
                longValue(row, "version"),
                PaymentAllocationTargetModel.valueOf(stringValue(row, "target_model")),
                uuidValue(row, "budget_monthly_detail_id"),
                uuidValue(row, "budget_contract_detail_id"),
                intValue(row, "budget_fiscal_year"),
                uuidValue(row, "target_project_id"),
                stringValue(row, "target_project_name"),
                uuidValue(row, "target_contract_id"),
                stringValue(row, "target_contract_number"),
                stringValue(row, "target_contract_name"),
                boolValue(row, "active"),
                MoneyCents.of(longValue(row, "allocation_amount_cents")));
    }

    private PaymentAllocationTargetPage.Item toTargetOption(Map<String, Object> row) {
        return new PaymentAllocationTargetPage.Item(
                intValue(row, "budget_fiscal_year"),
                uuidValue(row, "id"),
                uuidValue(row, "budget_project_id"),
                stringValue(row, "project_name"),
                intValue(row, "contract_fiscal_year"),
                uuidValue(row, "contract_id"),
                stringValue(row, "contract_number_raw"),
                stringValue(row, "contract_name"),
                stringValue(row, "payment_status_code"),
                localDate(row, "payment_date"),
                MoneyCents.of(longValue(row, "payment_amount_cents")),
                longValue(row, "version"));
    }

    private Map<String, Object> authorizedTarget(
            int budgetYear,
            UUID detailId,
            IamPrincipal principal,
            boolean requireAllocatable) {
        Map<String, Object> target = budgetMapper.findAllocationTargetView(budgetYear, detailId.toString());
        if (target == null) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "PAYMENT_ALLOCATION_TARGET_NOT_FOUND");
        }
        authorizationGuard.requireScope(resource(target, "project_"));
        authorizationGuard.requireScope(resource(target, "contract_"));
        if (requireAllocatable && (!boolValue(target, "detail_active")
                || !boolValue(target, "project_active")
                || !boolValue(target, "contract_active")
                || !"DETAIL".equals(stringValue(target, "model_version")))) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_CONTRACT_DETAIL_UNAVAILABLE");
        }
        if (requireAllocatable && !"PAID".equals(stringValue(target, "payment_status_code"))) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_TARGET_NOT_PAID");
        }
        return target;
    }

    private PaymentAllocationTargetView.Item toTargetAllocationItem(Map<String, Object> row) {
        long sourcePayment = longValue(row, "source_payment_amount_cents");
        long sourceAllocated = longValue(row, "source_allocated_amount_cents");
        if (sourceAllocated > sourcePayment) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT");
        }
        return new PaymentAllocationTargetView.Item(
                uuidValue(row, "id"),
                longValue(row, "version"),
                uuidValue(row, "execution_line_id"),
                intValue(row, "source_contract_fiscal_year"),
                uuidValue(row, "source_contract_id"),
                stringValue(row, "source_contract_number"),
                stringValue(row, "source_contract_name"),
                localDate(row, "actual_payment_date"),
                MoneyCents.of(sourcePayment),
                MoneyCents.of(sourceAllocated),
                MoneyCents.of(sourcePayment - sourceAllocated),
                boolValue(row, "active"),
                MoneyCents.of(longValue(row, "allocation_amount_cents")));
    }

    private PaymentAllocationSourcePage.Item toSourceOption(
            PaymentAllocationSource.PaidExecutionLineOption row) {
        if (row.allocatedAmountCents().value() > row.paymentAmountCents().value()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT");
        }
        return new PaymentAllocationSourcePage.Item(
                row.year(), row.contractId(), row.contractNumber(), row.contractName(), row.executionLineId(),
                row.actualPaymentDate(), row.paymentAmountCents(), row.version(), row.allocatedAmountCents(),
                MoneyCents.of(row.paymentAmountCents().value() - row.allocatedAmountCents().value()));
    }

    private String normalizeTargetQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) return null;
        String query = rawQuery.strip();
        if (query.length() > 200) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_TARGET_QUERY_NOT_ALLOWED");
        }
        return query;
    }

    private TargetCursor decodeTargetCursor(String encoded, String fingerprint) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            if (encoded.length() > 2_048) throw new IllegalArgumentException("cursor is too long");
            String[] parts = encoded.split("\\.", -1);
            if (parts.length != 3 || !fingerprint.equals(parts[0])) {
                throw new IllegalArgumentException("cursor does not match the query");
            }
            String projectName = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            return new TargetCursor(projectName, UUID.fromString(parts[2]).toString());
        } catch (RuntimeException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_TARGET_CURSOR_INVALID");
        }
    }

    private String encodeTargetCursor(Map<String, Object> row, String fingerprint) {
        return String.join(".", fingerprint,
                Base64.getUrlEncoder().withoutPadding().encodeToString(
                        stringValue(row, "project_name").getBytes(StandardCharsets.UTF_8)),
                stringValue(row, "id"));
    }

    private String targetQueryFingerprint(
            int contractYear,
            UUID executionLineId,
            String query,
            IamPrincipal principal) {
        var scope = principal.dataScope();
        String canonicalScope = Boolean.toString(scope.isAll()) + "|"
                + scope.departmentIds().stream().map(Object::toString).sorted().reduce((a, b) -> a + "," + b).orElse("") + "|"
                + scope.businessGroupIds().stream().map(Object::toString).sorted().reduce((a, b) -> a + "," + b).orElse("") + "|"
                + scope.ownerIds().stream().map(Object::toString).sorted().reduce((a, b) -> a + "," + b).orElse("");
        return AuditDigest.sha256(String.join("\n", Integer.toString(contractYear), executionLineId.toString(),
                Objects.toString(query, ""), principal.userId().toString(), canonicalScope));
    }

    private SourceCursor decodeSourceCursor(String encoded, String fingerprint) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            if (encoded.length() > 2_048) throw new IllegalArgumentException("cursor is too long");
            String[] parts = encoded.split("\\.", -1);
            if (parts.length != 3 || !fingerprint.equals(parts[0])) {
                throw new IllegalArgumentException("cursor does not match the query");
            }
            LocalDate paymentDate = LocalDate.parse(
                    new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
            return new SourceCursor(paymentDate, UUID.fromString(parts[2]).toString());
        } catch (RuntimeException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_SOURCE_CURSOR_INVALID");
        }
    }

    private String encodeSourceCursor(
            PaymentAllocationSource.PaidExecutionLineOption row,
            String fingerprint) {
        return String.join(".", fingerprint,
                Base64.getUrlEncoder().withoutPadding().encodeToString(
                        row.actualPaymentDate().toString().getBytes(StandardCharsets.UTF_8)),
                row.executionLineId().toString());
    }

    private String sourceQueryFingerprint(int budgetYear, UUID detailId, IamPrincipal principal) {
        return AuditDigest.sha256(String.join("\n", Integer.toString(budgetYear), detailId.toString(),
                principal.userId().toString(), scopeFingerprint(principal)));
    }

    private String scopeFingerprint(IamPrincipal principal) {
        var scope = principal.dataScope();
        String canonicalScope = Boolean.toString(scope.isAll()) + "|"
                + scope.departmentIds().stream().map(Object::toString).sorted().reduce((a, b) -> a + "," + b).orElse("") + "|"
                + scope.businessGroupIds().stream().map(Object::toString).sorted().reduce((a, b) -> a + "," + b).orElse("") + "|"
                + scope.ownerIds().stream().map(Object::toString).sorted().reduce((a, b) -> a + "," + b).orElse("");
        return AuditDigest.sha256(canonicalScope);
    }

    private void auditFailure(
            IamPrincipal principal,
            PaymentAllocationCommand command,
            String requestHash,
            RuntimeException exception) {
        String errorCode = exception instanceof BusinessException businessException
                ? businessException.code()
                : exception instanceof OptimisticLockingFailureException ? "OPTIMISTIC_LOCK_CONFLICT" : "WRITE_REJECTED";
        try {
            writeFailureAuditor.record(requestId(), principal.userId().toString(), "contract_payment_allocation",
                    command.id() == null ? "allocation" : command.id().toString(), "ALLOCATE", errorCode, requestHash);
        } catch (RuntimeException auditException) {
            LOGGER.warn("Failed-write audit unavailable: entityType=contract_payment_allocation errorCode={} auditFailure={}",
                    errorCode, auditException.getClass().getSimpleName());
        }
    }

    private Map<String, Object> allocationValues(
            int year,
            PaymentAllocationCommand command,
            IamPrincipal principal,
            String id) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("year", year);
        values.put("targetModel", command.targetModel().name());
        values.put("monthlyDetailId", command.monthlyDetailId() == null ? null : command.monthlyDetailId().toString());
        values.put("budgetContractDetailId", command.budgetContractDetailId() == null
                ? null : command.budgetContractDetailId().toString());
        values.put("legacyMonthlyDetailId", command.targetModel() == PaymentAllocationTargetModel.LEGACY_MONTHLY
                ? command.monthlyDetailId().toString() : null);
        values.put("executionLineId", command.executionLineId().toString());
        values.put("allocationAmountCents", command.allocationAmountCents().value());
        values.put("active", command.isActive());
        values.put("actorId", principal.userId().toString());
        return values;
    }

    private DataScopeResource resource(Map<String, Object> row) {
        return new DataScopeResource(uuidValue(row, "department_id"), uuidValue(row, "business_group_id"), uuidValue(row, "owner_id"));
    }

    private DataScopeResource resource(Map<String, Object> row, String prefix) {
        return new DataScopeResource(
                uuidValue(row, prefix + "department_id"),
                uuidValue(row, prefix + "business_group_id"),
                uuidValue(row, prefix + "owner_id"));
    }

    private void audit(IamPrincipal principal, Object before, PaymentAllocationResponse after, String action) {
        String beforeText = before == null ? "" : objectMapper.valueToTree(before).toString();
        String afterText = objectMapper.valueToTree(after).toString();
        auditWriter.record(new AuditCommand(requestId(), principal.userId().toString(), "contract_payment_allocation", after.id().toString(),
                action, "SUCCESS", before == null ? null : objectMapper.valueToTree(before), objectMapper.valueToTree(after),
                objectMapper.createObjectNode(), AuditDigest.sha256(beforeText), AuditDigest.sha256(afterText)));
    }

    private String requestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
            if (value instanceof String id) return id;
        }
        return "payment-allocation";
    }

    private static Object value(Map<String, Object> row, String key) {
        Object direct = row.get(key);
        if (direct != null || row.containsKey(key)) return direct;
        return row.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(key)).map(Map.Entry::getValue).findFirst().orElse(null);
    }

    private static String stringValue(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return value == null ? null : value.toString();
    }

    private static long longValue(Map<String, Object> row, String key) {
        return ((Number) value(row, key)).longValue();
    }

    private static int intValue(Map<String, Object> row, String key) {
        return ((Number) value(row, key)).intValue();
    }

    private static boolean boolValue(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return value instanceof Boolean bool ? bool : ((Number) value).intValue() != 0;
    }

    private static UUID uuidValue(Map<String, Object> row, String key) {
        String value = stringValue(row, key);
        return value == null ? null : UUID.fromString(value);
    }

    private static LocalDate localDate(Map<String, Object> row, String key) {
        Object value = value(row, key);
        if (value == null) return null;
        return value instanceof LocalDate date ? date : ((java.sql.Date) value).toLocalDate();
    }

    private record AllocationTarget(int contractYear, UUID contractId, DataScopeResource resource) {
    }

    private record TargetCursor(String projectName, String detailId) {
    }

    private record SourceCursor(LocalDate actualPaymentDate, String executionLineId) {
    }
}

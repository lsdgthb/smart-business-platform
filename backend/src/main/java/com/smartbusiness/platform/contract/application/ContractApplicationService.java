package com.smartbusiness.platform.contract.application;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.budget.infrastructure.BudgetMapper;
import com.smartbusiness.platform.common.api.BatchMutationLimits;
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
import com.smartbusiness.platform.contract.domain.ContractClauseTerms;
import com.smartbusiness.platform.contract.domain.ContractExecutionLine;
import com.smartbusiness.platform.contract.domain.ContractMainDetails;
import com.smartbusiness.platform.contract.domain.ContractNumber;
import com.smartbusiness.platform.contract.domain.PaymentStatus;
import com.smartbusiness.platform.contract.infrastructure.ContractFilterValuesParameters;
import com.smartbusiness.platform.contract.infrastructure.ContractMapper;
import com.smartbusiness.platform.contract.infrastructure.ContractQueryParameters;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.iam.authorization.DataScopeResource;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.dictionary.DictionaryResolver;
import com.smartbusiness.platform.year.FiscalYearService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Owns contract aggregates, their actual-payment child facts, and all write security boundaries. */
@Service
public class ContractApplicationService implements PaymentAllocationSource {

    public static final String CONTRACT_VIEW = "CONTRACT_VIEW";
    public static final String CONTRACT_EDIT = "CONTRACT_EDIT";
    private static final Route BATCH_SAVE_ROUTE = new Route("/api/v1/contract-years/{year}/sheet/batch-save");
    private static final Logger LOGGER = LoggerFactory.getLogger(ContractApplicationService.class);

    private final ContractMapper contractMapper;
    private final BudgetMapper budgetMapper;
    private final DictionaryResolver dictionaryResolver;
    private final ContractDepartmentOptionService departmentOptions;
    private final FiscalYearService fiscalYearService;
    private final AuthorizationGuard authorizationGuard;
    private final IdempotencyService idempotencyService;
    private final AuditWriter auditWriter;
    private final WriteFailureAuditor writeFailureAuditor;
    private final ContractRootLockProbe contractRootLockProbe;
    private final Validator validator;
    private final ObjectMapper objectMapper;

    public ContractApplicationService(
            ContractMapper contractMapper,
            BudgetMapper budgetMapper,
            DictionaryResolver dictionaryResolver,
            ContractDepartmentOptionService departmentOptions,
            FiscalYearService fiscalYearService,
            AuthorizationGuard authorizationGuard,
            IdempotencyService idempotencyService,
            AuditWriter auditWriter,
            WriteFailureAuditor writeFailureAuditor,
            ContractRootLockProbe contractRootLockProbe,
            Validator validator,
            ObjectMapper objectMapper) {
        this.contractMapper = contractMapper;
        this.budgetMapper = budgetMapper;
        this.dictionaryResolver = dictionaryResolver;
        this.departmentOptions = departmentOptions;
        this.fiscalYearService = fiscalYearService;
        this.authorizationGuard = authorizationGuard;
        this.idempotencyService = idempotencyService;
        this.auditWriter = auditWriter;
        this.writeFailureAuditor = writeFailureAuditor;
        this.contractRootLockProbe = contractRootLockProbe;
        this.validator = validator;
        this.objectMapper = objectMapper;
    }

    /**
     * Saves all supplied aggregates atomically. The Actor is trusted only after it is matched to the
     * server-authenticated principal; callers cannot nominate another actor to bypass idempotency.
     */
    @Transactional
    public ContractSheetBatchSaveResponse batchSave(ContractBatchSaveCommand command, Actor actor) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        try {
            if (!principal.userId().toString().equals(actor.id())) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "ACTOR_MISMATCH");
            }
            assertMutationLimit(command.items(), command.submittedEditableCellCount());
            validateItems(command.items());
            validateBatchIdentity(command.items());
            validateLedgerMode(command);
            Route route = command.clauseLedger()
                    ? new Route("/api/v1/contract-years/" + command.year() + "/sheet/clause-batch-save")
                    : BATCH_SAVE_ROUTE;
            return idempotencyService.execute(actor, route, command.idempotencyKey(), command.requestHash(),
                    new TypeReference<ContractSheetBatchSaveResponse>() { }, () -> saveBatch(command, principal));
        } catch (RuntimeException exception) {
            auditFailure(principal, command, exception);
            throw exception;
        }
    }

    /** Executes a bounded, scope-aware aggregate query without granting write permission. */
    public ContractSheetPage query(int year, ContractSheetQuery query) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizationGuard.requirePermission(CONTRACT_VIEW);
        ContractSheetQuery.ContractSort sort = effectiveSort(query);
        String filterFingerprint = filterFingerprint(query.filters());
        Cursor cursor = decodeCursor(query.cursor(), sort, filterFingerprint);
        ContractQueryParameters parameters = ContractQueryParameters.of(
                year, query.filters(), sort, cursor == null ? null : cursor.sortValue(), cursor == null ? null : cursor.id(),
                query.limit() + 1, principal.dataScope());
        List<Map<String, Object>> rows = contractMapper.selectContracts(parameters);
        boolean hasNext = rows.size() > query.limit();
        List<Map<String, Object>> pageRows = hasNext ? rows.subList(0, query.limit()) : rows;
        List<ContractSheetItem> items = toItems(pageRows);
        String nextCursor = hasNext && !pageRows.isEmpty()
                ? encodeCursor(pageRows.getLast(), sort, filterFingerprint) : null;
        return new ContractSheetPage(items, new ContractSheetPage.Page(query.limit(), hasNext, nextCursor));
    }

    /** Gets at most 500 visible values for one explicitly whitelisted field. */
    public List<String> filterValues(int year, ContractFilter.Field field, List<ContractFilter> filters) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizationGuard.requirePermission(CONTRACT_VIEW);
        ContractQueryParameters query = ContractQueryParameters.of(year, filters, null, null, null, 500, principal.dataScope());
        return contractMapper.selectFilterValues(new ContractFilterValuesParameters(query, field));
    }

    /** Returns the scope-filtered, active current-year contract selector used by budget editors. */
    public List<ContractOption> activeOptionsForBudget(int year) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        ContractQueryParameters query = ContractQueryParameters.forBudgetOptions(year,
                List.of(new ContractFilter(ContractFilter.Field.ACTIVE, ContractFilter.Operator.EQ, List.of("true"))),
                new ContractSheetQuery.ContractSort(ContractSheetQuery.ContractSort.Field.CONTRACT_NUMBER,
                        ContractSheetQuery.ContractSort.Direction.ASC),
                500, principal.dataScope());
        return contractMapper.selectContracts(query).stream().map(ContractApplicationService::toOption).toList();
    }

    static ContractOption toOption(Map<String, Object> row) {
        return new ContractOption(UUID.fromString(stringValue(row, "id")), intValue(row, "fiscal_year"),
                stringValue(row, "contract_number_raw"), stringValue(row, "name"), boolValue(row, "active"),
                longValue(row, "version"));
    }

    /**
     * Locks a selectable budget contract in the caller transaction and applies its data scope.
     * Budget writes call this rather than duplicating contract lifecycle rules or accepting a pending link.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public BudgetContractReference requireAuthorizedBudgetContract(int contractFiscalYear, UUID contractId) {
        Map<String, Object> contract = contractMapper.lockActiveContractForBudget(
                contractFiscalYear, contractId.toString());
        if (contract == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_CONTRACT_UNAVAILABLE");
        }
        authorizationGuard.requireScope(resource(contract));
        return new BudgetContractReference(
                intValue(contract, "fiscal_year"), UUID.fromString(stringValue(contract, "id")));
    }

    /**
     * Locks an already persisted budget link only to preserve the global contract-before-budget
     * mutation order. Authorization remains on the budget aggregate; this method deliberately does
     * not reveal contract fields or make an invisible historical link selectable.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockExistingBudgetContractReference(int contractFiscalYear, UUID contractId) {
        if (contractMapper.lockContractReference(contractFiscalYear, contractId.toString()) == null) {
            throw new OptimisticLockingFailureException("Linked budget contract no longer exists");
        }
    }

    /** Legacy same-year budget validation retained for the V2 monthly write endpoint. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireActiveBudgetContract(int year, UUID contractId) {
        requireAuthorizedBudgetContract(year, contractId);
    }

    /**
     * Internal allocation boundary reserved for Task 8. Its caller must already own the allocation
     * transaction; unpaid lines are intentionally indistinguishable from unavailable lines.
     */
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public PaidExecutionLine lockPaidExecutionLineForAllocation(int year, UUID executionLineId) {
        // Acquire the contract before the payment row, matching the contract write path.
        if (contractMapper.lockContractForAllocation(year, executionLineId.toString()) == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAID_EXECUTION_LINE_UNAVAILABLE");
        }
        Map<String, Object> line = contractMapper.lockPaidExecutionLineForAllocation(year, executionLineId.toString());
        if (line == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAID_EXECUTION_LINE_UNAVAILABLE");
        }
        authorizationGuard.requireScope(resource(line));
        return new PaidExecutionLine(UUID.fromString(stringValue(line, "id")), UUID.fromString(stringValue(line, "contract_id")),
                intValue(line, "fiscal_year"), localDate(line, "actual_payment_date"), cents(line, "payment_amount_cents"),
                longValue(line, "version"));
    }

    @Override
    @Transactional(readOnly = true)
    public PaidExecutionLineView findPaidExecutionLineForAllocation(int year, UUID executionLineId) {
        Map<String, Object> line = contractMapper.findPaidExecutionLineForAllocation(year, executionLineId.toString());
        if (line == null) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "PAYMENT_ALLOCATION_SOURCE_NOT_FOUND");
        }
        authorizationGuard.requireScope(resource(line));
        return new PaidExecutionLineView(
                UUID.fromString(stringValue(line, "id")),
                UUID.fromString(stringValue(line, "contract_id")),
                intValue(line, "fiscal_year"),
                stringValue(line, "contract_number_raw"),
                stringValue(line, "contract_name"),
                localDate(line, "actual_payment_date"),
                cents(line, "payment_amount_cents"),
                longValue(line, "version"));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PaidExecutionLineOption> findPaidExecutionLineOptions(
            int year,
            UUID contractId,
            LocalDate cursorPaymentDate,
            String cursorExecutionLineId,
            int limit) {
        List<Map<String, Object>> rows = contractMapper.findPaidExecutionLineOptions(
                year, contractId.toString(), cursorPaymentDate, cursorExecutionLineId, limit);
        if (!rows.isEmpty()) authorizationGuard.requireScope(resource(rows.getFirst()));
        return rows.stream().map(row -> new PaidExecutionLineOption(
                UUID.fromString(stringValue(row, "id")),
                UUID.fromString(stringValue(row, "contract_id")),
                intValue(row, "fiscal_year"),
                stringValue(row, "contract_number_raw"),
                stringValue(row, "contract_name"),
                localDate(row, "actual_payment_date"),
                cents(row, "payment_amount_cents"),
                longValue(row, "version"),
                cents(row, "allocated_amount_cents"))).toList();
    }

    private ContractSheetBatchSaveResponse saveBatch(ContractBatchSaveCommand command, IamPrincipal principal) {
        fiscalYearService.assertWritable(command.year());
        // Take the serial lock before any contract root locks for every batch that creates a group.
        if (command.items().stream().anyMatch(item -> item.id() == null)) {
            contractMapper.lockGroupSerialAllocation();
        }
        List<ContractUpsertCommand> ordered = command.items().stream()
                .sorted(Comparator.comparing(this::lockKey))
                .toList();
        List<ContractSheetItem> saved = new ArrayList<>();
        for (ContractUpsertCommand item : ordered) {
            saved.add(saveOne(command.year(), item, principal, command.clauseLedger()));
        }
        return new ContractSheetBatchSaveResponse(saved);
    }

    private ContractSheetItem saveOne(int year, ContractUpsertCommand command, IamPrincipal principal, boolean clauseLedger) {
        if (command.id() == null) {
            authorizationGuard.requireWrite(CONTRACT_EDIT, resource(command));
            validateDictionaries(command, year, Map.of());
            return create(year, command, principal);
        }
        contractRootLockProbe.beforeRootLockAttempt(command.id());
        Map<String, Object> before = contractMapper.lockContractById(command.id().toString());
        if (before == null || intValue(before, "fiscal_year") != year) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_NOT_FOUND");
        }
        contractRootLockProbe.afterRootLockAcquired(command.id());
        authorizationGuard.requireWrite(CONTRACT_EDIT, resource(before));
        authorizationGuard.requireWrite(CONTRACT_EDIT, resource(command));
        validateDictionaries(command, year, clauseLedger ? before : Map.of());
        String requestedNumber = ContractNumber.normalize(command.contractNumber());
        if (!requestedNumber.equals(stringValue(before, "contract_number_normalized"))) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_NUMBER_IMMUTABLE");
        }
        ContractSheetItem currentSnapshot = loadItem(command.id());
        if (longValue(before, "version") != command.version()) {
            throw new ContractOptimisticLockException(currentSnapshot);
        }
        ContractReferenceCounts referenceCounts = referenceCounts(command.id().toString());
        if (boolValue(before, "active") && !command.isActive() && hasReferences(referenceCounts)) {
            throw new ContractReferencedException(referenceCounts);
        }
        Map<String, Object> values = contractValues(year, command, principal, command.id().toString());
        if (clauseLedger) {
            values.put("payableAmountCents", before.get("payable_amount_cents"));
            values.put("accrualStatusCode", before.get("accrual_status_code"));
            values.put("lastYearAccrualCents", before.get("last_year_accrual_cents"));
            values.put("currentYearAccrualCents", before.get("current_year_accrual_cents"));
            values.put("currentYearBudgetCents", before.get("current_year_budget_cents"));
            values.put("writeOffAmountCents", before.get("write_off_amount_cents"));
        }
        values.put("expectedVersion", command.version());
        if (contractMapper.updateContract(values) != 1) {
            throw new ContractOptimisticLockException(currentSnapshot);
        }
        saveDetails(command.id(), command.details());
        syncExecutionLines(command.id(), command.executionLines(), principal, currentSnapshot);
        ContractSheetItem after = loadItem(command.id());
        audit(principal, before, after, "UPDATED");
        return after;
    }

    private ContractSheetItem create(int year, ContractUpsertCommand command, IamPrincipal principal) {
        ContractNumber number = ContractNumber.of(command.contractNumber());
        if (contractMapper.findContractByNormalizedNumber(number.normalized()) != null) {
            throw new BusinessException(HttpStatus.CONFLICT, "CONTRACT_NUMBER_EXISTS");
        }
        UUID id = UUID.randomUUID();
        Map<String, Object> values = contractValues(year, command, principal, id.toString());
        Long currentSerial = contractMapper.currentMaximumGroupSerial();
        values.put("groupSerial", currentSerial == null ? 1L : Math.incrementExact(currentSerial));
        values.put("contractNumberRaw", number.raw());
        values.put("contractNumberNormalized", number.normalized());
        try {
            contractMapper.insertContract(values);
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(HttpStatus.CONFLICT, "CONTRACT_NUMBER_EXISTS");
        }
        saveDetails(id, command.details());
        syncExecutionLines(id, command.executionLines(), principal, null);
        ContractSheetItem after = loadItem(id);
        audit(principal, null, after, "CREATED");
        return after;
    }

    private void syncExecutionLines(
            UUID contractId,
            List<ContractExecutionLineCommand> lines,
            IamPrincipal principal,
            ContractSheetItem currentSnapshot) {
        Map<String, Map<String, Object>> existing = new HashMap<>();
        for (Map<String, Object> line : contractMapper.lockExecutionLinesByContractId(contractId.toString())) {
            existing.put(stringValue(line, "id"), line);
        }
        Set<String> seenIds = new HashSet<>();
        for (int index = 0; index < lines.size(); index++) {
            ContractExecutionLineCommand line = lines.get(index);
            String lineId = line.id() == null ? UUID.randomUUID().toString() : line.id().toString();
            if (!seenIds.add(lineId)) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DUPLICATE_EXECUTION_LINE");
            }
            Map<String, Object> values = executionLineValues(contractId, line, principal, lineId, index);
            if (line.id() == null) {
                requirePaidAmount(values);
                contractMapper.insertExecutionLine(values);
                saveClauseTerms(values, line.clause());
                continue;
            }
            Map<String, Object> before = existing.get(lineId);
            if (before == null) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXECUTION_LINE_NOT_FOUND");
            }
            if (!boolValue(before, "active")) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXECUTION_LINE_RETIRED");
            }
            if (!line.isActive() && (PaymentStatus.PAID.name().equals(stringValue(before, "payment_status"))
                    || PaymentStatus.PAID.name().equals(line.paymentStatus()))) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAID_EXECUTION_LINE_RETIRE_FORBIDDEN");
            }
            if (longValue(before, "version") != line.version()) {
                throw new ContractOptimisticLockException(Objects.requireNonNull(currentSnapshot));
            }
            if (line.clause() != null) {
                preserveLegacyLineFacts(line, before, values);
            } else if (isClauseManaged(before)) {
                if (!matchesLegacyProjection(line, before)) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "USE_CONTRACT_CLAUSE_LEDGER");
                }
                continue;
            }
            requirePaidAmount(values);
            requireValidAllocationCapacity(lineId, before, values);
            values.put("expectedVersion", line.version());
            if (contractMapper.updateExecutionLine(values) != 1) {
                throw new ContractOptimisticLockException(Objects.requireNonNull(currentSnapshot,
                        "Existing execution lines require a current aggregate snapshot"));
            }
            saveClauseTerms(values, line.clause());
            if (!line.isActive()) {
                auditExecutionLineRetirement(principal, before, values);
            }
        }
    }

    private static void preserveLegacyLineFacts(
            ContractExecutionLineCommand line, Map<String, Object> before, Map<String, Object> values) {
        values.put("paymentStageCode", before.get("payment_stage_code"));
        values.put("expectedPaymentDate", before.get("expected_payment_date"));
        if (PaymentStatus.PAID.name().equals(line.paymentStatus())
                && PaymentStatus.PAID.name().equals(stringValue(before, "payment_status"))
                && Objects.equals(line.taxIncludedAmountCents(), cents(before, "tax_included_amount_cents"))) {
            values.put("paymentAmountCents", nullableMoney(cents(before, "payment_amount_cents")));
        }
        if ((line.taxIncludedAmountCents() == null || line.taxExcludedAmountCents() == null)
                && Objects.equals(line.taxIncludedAmountCents(), cents(before, "tax_included_amount_cents"))
                && Objects.equals(line.taxExcludedAmountCents(), cents(before, "tax_excluded_amount_cents"))) {
            values.put("inputTaxAmountCents", before.get("input_tax_amount_cents"));
        }
    }

    private void requireValidAllocationCapacity(String lineId, Map<String, Object> before, Map<String, Object> values) {
        String nextStatus = (String) values.get("paymentStatus");
        Long nextAmount = (Long) values.get("paymentAmountCents");
        if (nextStatus.equals(stringValue(before, "payment_status"))
                && Objects.equals(nextAmount, nullableMoney(cents(before, "payment_amount_cents")))) {
            return;
        }
        // The source row is already locked. Allocation writes acquire it before these same rows.
        long remaining = nextAmount == null ? 0L : nextAmount;
        for (Map<String, Object> allocation : budgetMapper.lockAllocationsByExecutionLineId(lineId)) {
            if (!boolValue(allocation, "active")) continue;
            if (!PaymentStatus.PAID.name().equals(nextStatus)) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_REQUIRES_PAID_SOURCE");
            }
            long allocated = longValue(allocation, "allocation_amount_cents");
            if (allocated < 0 || allocated > remaining) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT");
            }
            remaining -= allocated;
        }
    }

    private static void requirePaidAmount(Map<String, Object> values) {
        if (PaymentStatus.PAID.name().equals(values.get("paymentStatus")) && values.get("paymentAmountCents") == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_PAID_AMOUNT_REQUIRED");
        }
    }

    private void saveDetails(UUID id, ContractMainDetails details) {
        if (details == null) return;
        Map<String, Object> values = new HashMap<>();
        values.put("id", id.toString());
        values.put("vendorGroupName", blankToNull(details.vendorGroupName()));
        values.put("projectOwnerName", blankToNull(details.projectOwnerName()));
        values.put("handlerName", blankToNull(details.handlerName()));
        values.put("signatoryName", blankToNull(details.signatoryName()));
        values.put("originalCopyCount", details.originalCopyCount());
        values.put("exposureAmountCents", nullableMoney(details.exposureAmountCents()));
        values.put("executedExposureAmountCents", nullableMoney(details.executedExposureAmountCents()));
        values.put("requestDepartmentId", uuid(details.requestDepartmentId()));
        values.put("costDepartmentId", uuid(details.costDepartmentId()));
        values.put("remarks", details.remarks());
        contractMapper.updateContractDetails(values);
    }

    private void saveClauseTerms(Map<String, Object> values, ContractClauseTerms clause) {
        if (clause == null) return;
        values.put("clauseText", clause.text());
        values.put("clausePayableAmountCents", nullableMoney(clause.payableAmountCents()));
        values.put("clauseAccrualStatus", clause.accrualStatus() == null ? null : clause.accrualStatus().name());
        values.put("clauseAccrualDate", clause.accrualDate());
        values.put("clauseAccrualAmountCents", nullableMoney(clause.accrualAmountCents()));
        values.put("clausePaymentStatus", clause.paymentStatus() == null ? null : clause.paymentStatus().name());
        values.put("clausePaymentDate", clause.paymentDate());
        contractMapper.updateClauseTerms(values);
    }

    private static boolean isClauseManaged(Map<String, Object> before) {
        return before.get("payment_clause_text") != null || before.get("payable_amount_cents") != null
                || before.get("accrual_status_code") != null || before.get("accrual_date") != null
                || before.get("accrual_amount_cents") != null || before.get("clause_payment_status") != null
                || before.get("clause_payment_date") != null;
    }

    private static boolean matchesLegacyProjection(ContractExecutionLineCommand line, Map<String, Object> row) {
        return line.sortOrder() == intValue(row, "sort_order")
                && line.isActive() == boolValue(row, "active")
                && Objects.equals(line.paymentStageCode(), stringValue(row, "payment_stage_code"))
                && Objects.equals(line.paymentStatus(), stringValue(row, "payment_status"))
                && Objects.equals(line.expectedPaymentDate(), localDate(row, "expected_payment_date"))
                && Objects.equals(line.actualPaymentDate(), localDate(row, "actual_payment_date"))
                && Objects.equals(line.paymentAmountCents(), cents(row, "payment_amount_cents"))
                && Objects.equals(line.taxIncludedAmountCents(), cents(row, "tax_included_amount_cents"))
                && Objects.equals(line.taxExcludedAmountCents(), cents(row, "tax_excluded_amount_cents"))
                && Objects.equals(line.inputTaxAmountCents(), cents(row, "input_tax_amount_cents"));
    }

    private Map<String, Object> contractValues(int year, ContractUpsertCommand command, IamPrincipal principal, String id) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("year", year);
        values.put("name", command.name().trim());
        values.put("active", command.isActive());
        values.put("counterparty", blankToNull(command.counterparty()));
        values.put("signedDate", command.signedDate());
        values.put("effectiveStartDate", command.effectiveStartDate());
        values.put("expirationDate", command.expirationDate());
        values.put("totalAmountCents", nullableMoney(command.totalAmountCents()));
        values.put("payableAmountCents", nullableMoney(command.payableAmountCents()));
        values.put("archiveStatusCode", command.archiveStatusCode());
        values.put("contractStatusCode", command.contractStatusCode());
        values.put("autoRenewCode", command.autoRenewCode());
        values.put("exposureCode", command.exposureCode());
        values.put("accrualStatusCode", command.accrualStatusCode());
        values.put("lastYearAccrualCents", nullableMoney(command.lastYearAccrualCents()));
        values.put("currentYearAccrualCents", nullableMoney(command.currentYearAccrualCents()));
        values.put("currentYearBudgetCents", nullableMoney(command.currentYearBudgetCents()));
        values.put("writeOffAmountCents", nullableMoney(command.writeOffAmountCents()));
        values.put("procurementMajorCode", command.procurementMajorCode());
        values.put("procurementMinorCode", command.procurementMinorCode());
        values.put("procurementFiveCode", command.procurementFiveCode());
        values.put("tb1Code", command.tb1Code());
        values.put("tb2Code", command.tb2Code());
        values.put("tb3Code", command.tb3Code());
        values.put("departmentId", uuid(command.departmentId()));
        values.put("businessGroupId", uuid(command.businessGroupId()));
        values.put("ownerId", uuid(command.ownerId()));
        values.put("actorId", principal.userId().toString());
        return values;
    }

    private Map<String, Object> executionLineValues(
            UUID contractId, ContractExecutionLineCommand command, IamPrincipal principal, String id, int index) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("contractId", contractId.toString());
        values.put("sortOrder", command.clause() == null && command.sortOrder() == 0 ? index : command.sortOrder());
        values.put("paymentStageCode", command.paymentStageCode());
        values.put("paymentStatus", command.paymentStatus());
        values.put("expectedPaymentDate", command.expectedPaymentDate());
        values.put("actualPaymentDate", command.actualPaymentDate());
        values.put("paymentAmountCents", nullableMoney(command.paymentAmountCents()));
        values.put("taxIncludedAmountCents", nullableMoney(command.taxIncludedAmountCents()));
        values.put("taxExcludedAmountCents", nullableMoney(command.taxExcludedAmountCents()));
        values.put("inputTaxAmountCents", nullableMoney(command.inputTaxAmountCents()));
        values.put("active", command.isActive());
        values.put("actorId", principal.userId().toString());
        return values;
    }

    private void validateDictionaries(ContractUpsertCommand command, int year, Map<String, Object> before) {
        requireChangedDictionary(command.archiveStatusCode(), "CONTRACT_ARCHIVE_STATUS", year, before, "archive_status_code");
        requireChangedDictionary(command.contractStatusCode(), "CONTRACT_STATUS", year, before, "contract_status_code");
        requireChangedDictionary(command.autoRenewCode(), "CONTRACT_AUTO_RENEW", year, before, "auto_renew_code");
        requireChangedDictionary(command.exposureCode(), "CONTRACT_EXPOSURE", year, before, "exposure_code");
        requireChangedDictionary(command.accrualStatusCode(), "CONTRACT_ACCRUAL_STATUS", year, before, "accrual_status_code");
        requireChangedDictionary(command.procurementMajorCode(), "CONTRACT_PROCUREMENT_MAJOR", year, before, "procurement_major_code");
        requireChangedDictionary(command.procurementMinorCode(), "CONTRACT_PROCUREMENT_MINOR", year, before, "procurement_minor_code");
        requireChangedDictionary(command.procurementFiveCode(), "CONTRACT_PROCUREMENT_FIVE", year, before, "procurement_five_code");
        requireChangedDictionary(command.tb1Code(), "CONTRACT_TB1", year, before, "tb1_code");
        requireChangedDictionary(command.tb2Code(), "CONTRACT_TB2", year, before, "tb2_code");
        requireChangedDictionary(command.tb3Code(), "CONTRACT_TB3", year, before, "tb3_code");
        UUID requestDepartmentId = command.details() == null ? null : command.details().requestDepartmentId();
        UUID costDepartmentId = command.details() == null ? null : command.details().costDepartmentId();
        requireChangedDepartment(requestDepartmentId, before, "request_department_id");
        requireChangedDepartment(costDepartmentId, before, "cost_department_id");
        for (ContractExecutionLineCommand line : command.executionLines()) {
            if (line.clause() == null) requireDictionary(line.paymentStageCode(), "CONTRACT_PAYMENT_STAGE", year);
        }
    }

    private void requireChangedDictionary(String code, String type, int year, Map<String, Object> before, String column) {
        if (!Objects.equals(code, stringValue(before, column))) requireDictionary(code, type, year);
    }

    private void requireDictionary(String code, String type, int year) {
        if (code != null) dictionaryResolver.requireActive(code, type, year);
    }

    private void requireChangedDepartment(UUID id, Map<String, Object> before, String column) {
        if (!Objects.equals(id, uuidValue(before, column))) {
            departmentOptions.requireActive(id);
        }
    }

    private ContractSheetItem loadItem(UUID id) {
        Map<String, Object> row = contractMapper.findContractById(id.toString());
        if (row == null) throw new IllegalStateException("Contract disappeared after a write");
        return toItems(List.of(row)).getFirst();
    }

    List<ContractSheetItem> toItems(List<Map<String, Object>> rows) {
        if (rows.isEmpty()) return List.of();
        List<String> ids = rows.stream().map(row -> stringValue(row, "id")).toList();
        Map<String, List<ContractExecutionLine>> linesByContract = new HashMap<>();
        for (Map<String, Object> line : contractMapper.selectExecutionLinesByContractIds(ids)) {
            linesByContract.computeIfAbsent(stringValue(line, "contract_id"), ignored -> new ArrayList<>()).add(toLine(line));
        }
        Map<String, ContractReferenceCounts> referencesByContract = new HashMap<>();
        for (Map<String, Object> reference : contractMapper.selectReferenceCountsByContractIds(ids)) {
            referencesByContract.put(stringValue(reference, "contract_id"), new ContractReferenceCounts(
                    intValue(reference, "budget_projects"), intValue(reference, "payment_allocations"), intValue(reference, "incidents")));
        }
        return rows.stream().map(row -> new ContractSheetItem(
                UUID.fromString(stringValue(row, "id")), intValue(row, "fiscal_year"), stringValue(row, "contract_number_raw"),
                stringValue(row, "name"), boolValue(row, "active"), longValue(row, "version"), stringValue(row, "counterparty"),
                localDate(row, "signed_date"), localDate(row, "effective_start_date"), localDate(row, "expiration_date"),
                cents(row, "total_amount_cents"), cents(row, "payable_amount_cents"), stringValue(row, "archive_status_code"),
                stringValue(row, "contract_status_code"), stringValue(row, "auto_renew_code"), stringValue(row, "exposure_code"),
                stringValue(row, "accrual_status_code"), cents(row, "last_year_accrual_cents"), cents(row, "current_year_accrual_cents"),
                cents(row, "current_year_budget_cents"), cents(row, "write_off_amount_cents"), stringValue(row, "procurement_major_code"),
                stringValue(row, "procurement_minor_code"), stringValue(row, "procurement_five_code"), stringValue(row, "tb1_code"),
                stringValue(row, "tb2_code"), stringValue(row, "tb3_code"), uuidValue(row, "department_id"), uuidValue(row, "business_group_id"),
                uuidValue(row, "owner_id"), linesByContract.getOrDefault(stringValue(row, "id"), List.of()),
                referencesByContract.getOrDefault(stringValue(row, "id"), ContractReferenceCounts.none()),
                stringValue(row, "group_serial"), toMainDetails(row), legacyFinancialReview(row))).toList();
    }

    private static ContractMainDetails toMainDetails(Map<String, Object> row) {
        return new ContractMainDetails(stringValue(row, "vendor_group_name"), stringValue(row, "project_owner_name"),
                stringValue(row, "handler_name"), stringValue(row, "signatory_name"),
                row.get("original_copy_count") == null ? null : intValue(row, "original_copy_count"),
                cents(row, "exposure_amount_cents"), cents(row, "executed_exposure_amount_cents"),
                uuidValue(row, "request_department_id"), uuidValue(row, "cost_department_id"), stringValue(row, "remarks"));
    }

    private static ContractLegacyFinancialReview legacyFinancialReview(Map<String, Object> row) {
        MoneyCents payable = cents(row, "payable_amount_cents");
        MoneyCents lastAccrual = cents(row, "last_year_accrual_cents");
        MoneyCents currentAccrual = cents(row, "current_year_accrual_cents");
        String accrualStatus = stringValue(row, "accrual_status_code");
        if (payable == null && lastAccrual == null && currentAccrual == null && accrualStatus == null) return null;
        return new ContractLegacyFinancialReview(ContractLegacyFinancialReview.Source.CONTRACT_ROOT,
                ContractLegacyFinancialReview.Status.NEEDS_REVIEW, payable, accrualStatus, lastAccrual, currentAccrual);
    }

    private ContractExecutionLine toLine(Map<String, Object> row) {
        String accrualStatus = stringValue(row, "accrual_status_code");
        String clauseStatus = stringValue(row, "clause_payment_status");
        PaymentStatus legacyStatus = PaymentStatus.valueOf(stringValue(row, "payment_status"));
        LocalDate actualDate = localDate(row, "actual_payment_date");
        MoneyCents inclusive = cents(row, "tax_included_amount_cents");
        MoneyCents exclusive = cents(row, "tax_excluded_amount_cents");
        ContractClauseTerms.ClausePaymentStatus status = clauseStatus != null
                ? ContractClauseTerms.ClausePaymentStatus.valueOf(clauseStatus)
                : legacyStatus == PaymentStatus.PAID ? ContractClauseTerms.ClausePaymentStatus.PAID : null;
        LocalDate clauseDate = localDate(row, "clause_payment_date");
        ContractClauseTerms clause = new ContractClauseTerms(stringValue(row, "payment_clause_text"),
                cents(row, "payable_amount_cents"), accrualStatus == null ? null : ContractClauseTerms.AccrualStatus.valueOf(accrualStatus),
                localDate(row, "accrual_date"), cents(row, "accrual_amount_cents"), status,
                clauseDate == null && clauseStatus == null ? actualDate : clauseDate);
        String calculatedTax = inclusive == null || exclusive == null ? null
                : Long.toString(inclusive.value() - exclusive.value());
        return new ContractExecutionLine(UUID.fromString(stringValue(row, "id")), longValue(row, "version"), intValue(row, "sort_order"),
                stringValue(row, "payment_stage_code"), legacyStatus, localDate(row, "expected_payment_date"), actualDate,
                cents(row, "payment_amount_cents"), inclusive, exclusive, cents(row, "input_tax_amount_cents"),
                boolValue(row, "active"), clause, calculatedTax);
    }

    private void auditExecutionLineRetirement(
            IamPrincipal principal,
            Map<String, Object> before,
            Map<String, Object> persistedValues) {
        Map<String, Object> after = new HashMap<>(before);
        after.putAll(persistedValues);
        after.put("version", longValue(before, "version") + 1);
        String beforeText = objectMapper.valueToTree(before).toString();
        String afterText = objectMapper.valueToTree(after).toString();
        auditWriter.record(new AuditCommand(requestId(), principal.userId().toString(), "contract_execution_line",
                stringValue(before, "id"), "RETIRED", "SUCCESS", objectMapper.valueToTree(before),
                objectMapper.valueToTree(after), objectMapper.createObjectNode(), AuditDigest.sha256(beforeText),
                AuditDigest.sha256(afterText)));
    }

    private void audit(IamPrincipal principal, Object before, ContractSheetItem after, String action) {
        String beforeText = before == null ? "" : objectMapper.valueToTree(before).toString();
        String afterText = objectMapper.valueToTree(after).toString();
        auditWriter.record(new AuditCommand(requestId(), principal.userId().toString(), "contract", after.id().toString(), action,
                "SUCCESS", before == null ? null : objectMapper.valueToTree(before), objectMapper.valueToTree(after),
                objectMapper.createObjectNode(), AuditDigest.sha256(beforeText), AuditDigest.sha256(afterText)));
    }

    private ContractReferenceCounts referenceCounts(String contractId) {
        return contractMapper.selectReferenceCountsByContractIds(List.of(contractId)).stream()
                .findFirst()
                .map(reference -> new ContractReferenceCounts(
                        intValue(reference, "budget_projects"), intValue(reference, "payment_allocations"), intValue(reference, "incidents")))
                .orElseGet(ContractReferenceCounts::none);
    }

    private boolean hasReferences(ContractReferenceCounts referenceCounts) {
        return referenceCounts.budgetProjects() > 0 || referenceCounts.paymentAllocations() > 0 || referenceCounts.incidents() > 0;
    }

    /**
     * Applies the HTTP transport's exact submitted-property count before the request reaches persistence.
     * Identifiers and optimistic-lock versions are excluded by the transport counter, while explicit nulls count.
     */
    private static void assertMutationLimit(List<ContractUpsertCommand> commands, long submittedEditableCellCount) {
        if (commands == null || commands.isEmpty() || BatchMutationLimits.exceedsRootLimit(commands.size())
                || BatchMutationLimits.exceedsEditableCellLimit(submittedEditableCellCount)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BATCH_MUTATION_LIMIT_EXCEEDED");
        }
    }

    private void validateItems(List<ContractUpsertCommand> commands) {
        for (ContractUpsertCommand command : commands) {
            var violations = validator.validate(command);
            if (!violations.isEmpty()) {
                throw new ConstraintViolationException(violations);
            }
        }
    }

    private void validateLedgerMode(ContractBatchSaveCommand command) {
        for (ContractUpsertCommand item : command.items()) {
            if (command.clauseLedger()) {
                authorizationGuard.requireWrite(CONTRACT_EDIT, resource(item));
                if (item.payableAmountCents() != null || item.accrualStatusCode() != null
                        || item.lastYearAccrualCents() != null || item.currentYearAccrualCents() != null
                        || item.currentYearBudgetCents() != null || item.writeOffAmountCents() != null) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "LEGACY_CONTRACT_FINANCE_READ_ONLY");
                }
            } else if (item.details() != null) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "USE_CONTRACT_CLAUSE_LEDGER");
            }
            for (ContractExecutionLineCommand line : item.executionLines()) {
                if (command.clauseLedger() && line.clause() == null) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_CLAUSE_REQUIRED");
                }
                if (command.clauseLedger() && (line.paymentStageCode() != null || line.expectedPaymentDate() != null)) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "LEGACY_EXECUTION_FIELDS_READ_ONLY");
                }
                if (!command.clauseLedger() && line.clause() != null) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "USE_CONTRACT_CLAUSE_LEDGER");
                }
            }
        }
    }

    private void auditFailure(IamPrincipal principal, ContractBatchSaveCommand command, RuntimeException exception) {
        ContractUpsertCommand item = command.items().isEmpty() ? null : command.items().getFirst();
        boolean deactivation = item != null && item.id() != null && !item.isActive();
        String errorCode = failureCode(exception);
        try {
            writeFailureAuditor.record(requestId(), principal.userId().toString(), "contract",
                    item == null || item.id() == null ? "batch" : item.id().toString(),
                    deactivation ? "DEACTIVATED" : "BATCH_SAVE", errorCode, command.requestHash().value());
        } catch (RuntimeException auditException) {
            LOGGER.warn("Failed-write audit unavailable: entityType=contract errorCode={} auditFailure={}",
                    errorCode, auditException.getClass().getSimpleName());
        }
    }

    private String failureCode(RuntimeException exception) {
        if (exception instanceof ContractReferencedException) return "CONTRACT_REFERENCED";
        if (exception instanceof ContractOptimisticLockException) return "OPTIMISTIC_LOCK_CONFLICT";
        if (exception instanceof ConstraintViolationException) return "VALIDATION_FAILED";
        if (exception instanceof BusinessException businessException) return businessException.code();
        if (exception instanceof org.springframework.dao.OptimisticLockingFailureException) return "OPTIMISTIC_LOCK_CONFLICT";
        return "WRITE_REJECTED";
    }

    private void validateBatchIdentity(List<ContractUpsertCommand> commands) {
        Set<String> numbers = new HashSet<>();
        Set<UUID> ids = new HashSet<>();
        for (ContractUpsertCommand command : commands) {
            if (!numbers.add(ContractNumber.normalize(command.contractNumber()))) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DUPLICATE_CONTRACT_IN_BATCH");
            }
            if (command.id() != null && !ids.add(command.id())) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DUPLICATE_CONTRACT_IN_BATCH");
            }
        }
    }

    private String lockKey(ContractUpsertCommand command) {
        return command.id() == null ? "1:" + ContractNumber.normalize(command.contractNumber()) : "0:" + command.id();
    }

    private DataScopeResource resource(ContractUpsertCommand command) {
        return new DataScopeResource(command.departmentId(), command.businessGroupId(), command.ownerId());
    }

    private DataScopeResource resource(Map<String, Object> row) {
        return new DataScopeResource(uuidValue(row, "department_id"), uuidValue(row, "business_group_id"), uuidValue(row, "owner_id"));
    }

    private Cursor decodeCursor(
            String encoded,
            ContractSheetQuery.ContractSort expectedSort,
            String expectedFilterFingerprint) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            String[] parts = encoded.split("\\.", -1);
            if (parts.length != 5) throw new IllegalArgumentException("invalid cursor");
            ContractSheetQuery.ContractSort.Field field = ContractSheetQuery.ContractSort.Field.valueOf(decodeCursorPart(parts[0]));
            ContractSheetQuery.ContractSort.Direction direction = ContractSheetQuery.ContractSort.Direction.valueOf(decodeCursorPart(parts[1]));
            String filterFingerprint = decodeCursorPart(parts[2]);
            String sortValue = decodeCursorPart(parts[3]);
            UUID.fromString(parts[4]);
            if (field != expectedSort.field() || direction != expectedSort.direction()
                    || !filterFingerprint.equals(expectedFilterFingerprint)) {
                throw new IllegalArgumentException("cursor does not match the query");
            }
            return new Cursor(sortValue, parts[4]);
        } catch (RuntimeException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_CURSOR_INVALID");
        }
    }

    private String encodeCursor(
            Map<String, Object> row,
            ContractSheetQuery.ContractSort sort,
            String filterFingerprint) {
        String sortValue = switch (sort.field()) {
            case CONTRACT_NUMBER -> stringValue(row, "contract_number_normalized");
            case NAME -> stringValue(row, "name");
            case EXPIRATION_DATE -> {
                LocalDate date = localDate(row, "expiration_date");
                yield date == null ? "" : date.toString();
            }
            case ACTIVE -> Boolean.toString(boolValue(row, "active"));
            case GROUP_SERIAL -> stringValue(row, "group_serial");
            case YEAR -> stringValue(row, "fiscal_year");
        };
        return String.join(".", encodeCursorPart(sort.field().name()), encodeCursorPart(sort.direction().name()),
                encodeCursorPart(filterFingerprint), encodeCursorPart(sortValue), stringValue(row, "id"));
    }

    private ContractSheetQuery.ContractSort effectiveSort(ContractSheetQuery query) {
        return query.sort().isEmpty() ? new ContractSheetQuery.ContractSort(
                ContractSheetQuery.ContractSort.Field.CONTRACT_NUMBER, ContractSheetQuery.ContractSort.Direction.ASC)
                : query.sort().getFirst();
    }

    private String filterFingerprint(List<ContractFilter> filters) {
        String canonicalFilters = filters.stream()
                .map(filter -> filter.field().name() + ':' + filter.operator().name() + ':'
                        + filter.values().stream().map(this::encodeCursorPart).reduce((left, right) -> left + ',' + right).orElse(""))
                .sorted()
                .reduce((left, right) -> left + '\n' + right)
                .orElse("");
        return AuditDigest.sha256(canonicalFilters);
    }

    private String encodeCursorPart(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private String decodeCursorPart(String value) {
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }

    private String requestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
            if (value instanceof String id) return id;
        }
        return "contract";
    }

    private static Object value(Map<String, Object> row, String key) {
        Object direct = row.get(key);
        if (direct != null || row.containsKey(key)) return direct;
        return row.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(key)).map(Map.Entry::getValue).findFirst().orElse(null);
    }

    static String stringValue(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return value == null ? null : value.toString();
    }

    private static long longValue(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return ((Number) value).longValue();
    }

    private static int intValue(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return ((Number) value).intValue();
    }

    static boolean boolValue(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return value instanceof Boolean bool ? bool : ((Number) value).intValue() != 0;
    }

    static LocalDate localDate(Map<String, Object> row, String key) {
        Object value = value(row, key);
        if (value == null) return null;
        if (value instanceof LocalDate date) return date;
        if (value instanceof Date date) return date.toLocalDate();
        return LocalDate.parse(value.toString());
    }

    private static MoneyCents cents(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return value == null ? null : MoneyCents.of(((Number) value).longValue());
    }

    private static Object nullableMoney(MoneyCents value) {
        return value == null ? null : value.value();
    }

    private static String uuid(UUID value) {
        return value == null ? null : value.toString();
    }

    private static UUID uuidValue(Map<String, Object> row, String key) {
        String value = stringValue(row, key);
        return value == null ? null : UUID.fromString(value);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private record Cursor(String sortValue, String id) {
    }
}

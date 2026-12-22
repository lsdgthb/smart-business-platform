package com.smartbusiness.platform.budget.application;

import java.util.ArrayList;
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
import com.smartbusiness.platform.contract.application.ContractApplicationService;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.authorization.DataScopeResource;
import com.smartbusiness.platform.year.FiscalYearService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Owns atomic month-free detail-model writes without changing the legacy monthly endpoint. */
@Service
public class BudgetDetailApplicationService {

    private static final Route BATCH_SAVE_ROUTE =
            new Route("/api/v1/budget-years/{year}/projects/detail-batch-save");
    private static final Logger LOGGER = LoggerFactory.getLogger(BudgetDetailApplicationService.class);

    private final BudgetMapper budgetMapper;
    private final BudgetApplicationService budgetApplicationService;
    private final BudgetDetailValidationService validationService;
    private final ContractApplicationService contractApplicationService;
    private final FiscalYearService fiscalYearService;
    private final AuthorizationGuard authorizationGuard;
    private final IdempotencyService idempotencyService;
    private final AuditWriter auditWriter;
    private final WriteFailureAuditor writeFailureAuditor;
    private final ObjectMapper objectMapper;

    public BudgetDetailApplicationService(
            BudgetMapper budgetMapper,
            BudgetApplicationService budgetApplicationService,
            BudgetDetailValidationService validationService,
            ContractApplicationService contractApplicationService,
            FiscalYearService fiscalYearService,
            AuthorizationGuard authorizationGuard,
            IdempotencyService idempotencyService,
            AuditWriter auditWriter,
            WriteFailureAuditor writeFailureAuditor,
            ObjectMapper objectMapper) {
        this.budgetMapper = budgetMapper;
        this.budgetApplicationService = budgetApplicationService;
        this.validationService = validationService;
        this.contractApplicationService = contractApplicationService;
        this.fiscalYearService = fiscalYearService;
        this.authorizationGuard = authorizationGuard;
        this.idempotencyService = idempotencyService;
        this.auditWriter = auditWriter;
        this.writeFailureAuditor = writeFailureAuditor;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public BudgetBatchSaveResponse batchSave(BudgetDetailBatchSaveCommand command, Actor actor) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        try {
            if (!principal.userId().toString().equals(actor.id())) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "ACTOR_MISMATCH");
            }
            assertMutationLimit(command);
            validateBatchIdentity(command.items());
            return idempotencyService.execute(actor, BATCH_SAVE_ROUTE, command.idempotencyKey(), command.requestHash(),
                    new TypeReference<BudgetBatchSaveResponse>() { }, () -> saveBatch(command, principal));
        } catch (RuntimeException exception) {
            auditFailure(principal, command, exception);
            throw exception;
        }
    }

    private BudgetBatchSaveResponse saveBatch(BudgetDetailBatchSaveCommand command, IamPrincipal principal) {
        fiscalYearService.assertWritable(command.year());
        List<BudgetDetailProjectCommand> ordered = command.items().stream()
                .sorted(Comparator.comparing(project -> project.id() == null
                        ? "1:" + project.projectName().trim() : "0:" + project.id()))
                .toList();
        Map<UUID, ExistingDetailIdentity> preReadIdentities = preReadDetailIdentities(ordered);
        lockContractReferences(ordered, preReadIdentities);
        lockExistingProjects(ordered);
        List<BudgetProjectItem> saved = new ArrayList<>();
        List<BudgetWarning> warnings = new ArrayList<>();
        for (BudgetDetailProjectCommand project : command.items()) {
            BudgetProjectItem item;
            if (project.id() == null) {
                authorizationGuard.requireWrite(BudgetApplicationService.BUDGET_EDIT, resource(project));
                if (project.modelVersion() != BudgetModelVersion.DETAIL) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_MODEL_VERSION_MISMATCH");
                }
                validationService.validateProject(command.year(), project);
                item = create(command.year(), project, principal);
            } else {
                item = update(command.year(), project, principal, preReadIdentities);
            }
            saved.add(item);
            budgetApplicationService.warningFor(item).ifPresent(warnings::add);
        }
        return new BudgetBatchSaveResponse(saved, warnings);
    }

    /** Locks roots canonically while keeping the public batch response aligned with request order. */
    private void lockExistingProjects(List<BudgetDetailProjectCommand> projects) {
        projects.stream()
                .map(BudgetDetailProjectCommand::id)
                .filter(Objects::nonNull)
                .map(UUID::toString)
                .sorted()
                .forEach(budgetMapper::lockProjectById);
    }

    private Map<UUID, ExistingDetailIdentity> preReadDetailIdentities(
            List<BudgetDetailProjectCommand> projects) {
        List<String> ids = projects.stream()
                .flatMap(project -> project.contractDetails().stream())
                .map(BudgetContractDetailCommand::id)
                .filter(Objects::nonNull)
                .map(UUID::toString)
                .sorted()
                .toList();
        if (ids.isEmpty()) return Map.of();
        Map<UUID, ExistingDetailIdentity> identities = new HashMap<>();
        for (Map<String, Object> row : budgetMapper.selectContractDetailIdentitiesByIds(ids)) {
            ExistingDetailIdentity identity = identity(row);
            identities.put(identity.id(), identity);
        }
        return Map.copyOf(identities);
    }

    private void lockContractReferences(
            List<BudgetDetailProjectCommand> projects,
            Map<UUID, ExistingDetailIdentity> preReadIdentities) {
        Map<ContractKey, Boolean> locks = new HashMap<>();
        for (BudgetDetailProjectCommand project : projects) {
            for (BudgetContractDetailCommand detail : project.contractDetails()) {
                ExistingDetailIdentity existing = detail.id() == null ? null : preReadIdentities.get(detail.id());
                if (existing != null) {
                    locks.putIfAbsent(new ContractKey(existing.contractFiscalYear(), existing.contractId()), false);
                }
                if (requiresContractAuthorization(project, detail, preReadIdentities)) {
                    locks.merge(new ContractKey(detail.contractFiscalYear(), detail.contractId()), true,
                            (current, required) -> current || required);
                }
            }
        }
        locks.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparingInt(ContractKey::year)
                        .thenComparing(key -> key.id().toString())))
                .forEach(entry -> {
                    ContractKey key = entry.getKey();
                    if (entry.getValue()) {
                        contractApplicationService.requireAuthorizedBudgetContract(key.year(), key.id());
                    } else {
                        contractApplicationService.lockExistingBudgetContractReference(key.year(), key.id());
                    }
                });
    }

    private boolean requiresContractAuthorization(
            BudgetDetailProjectCommand project,
            BudgetContractDetailCommand detail,
            Map<UUID, ExistingDetailIdentity> preReadIdentities) {
        if (detail.id() == null || project.id() == null) return true;
        ExistingDetailIdentity identity = preReadIdentities.get(detail.id());
        return identity == null
                || !identity.projectId().equals(project.id())
                || identity.contractFiscalYear() != detail.contractFiscalYear()
                || !identity.contractId().equals(detail.contractId())
                || (!identity.active() && detail.isActive());
    }

    private BudgetProjectItem create(int year, BudgetDetailProjectCommand command, IamPrincipal principal) {
        UUID projectId = UUID.randomUUID();
        List<PreparedDetail> details = prepareDetails(command.contractDetails());
        BudgetDetailFormula.FormulaResult formula = BudgetDetailFormula.calculate(
                details.stream().map(PreparedDetail::formulaInput).toList());
        budgetMapper.insertDetailProject(projectValues(year, projectId, command, formula, principal));
        for (PreparedDetail detail : details) {
            budgetMapper.insertContractDetail(detailValues(year, projectId, detail, principal));
        }
        BudgetProjectItem after = budgetApplicationService.loadItem(projectId, principal.dataScope());
        audit(principal, null, after, "CREATED");
        return after;
    }

    private BudgetProjectItem update(
            int year,
            BudgetDetailProjectCommand command,
            IamPrincipal principal,
            Map<UUID, ExistingDetailIdentity> preReadIdentities) {
        Map<String, Object> beforeRow = budgetMapper.lockProjectById(command.id().toString());
        if (beforeRow == null || intValue(beforeRow, "fiscal_year") != year) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_PROJECT_NOT_FOUND");
        }
        authorizationGuard.requireWrite(BudgetApplicationService.BUDGET_EDIT, resource(beforeRow));
        authorizationGuard.requireWrite(BudgetApplicationService.BUDGET_EDIT, resource(command));
        if (longValue(beforeRow, "version") != command.version()) {
            throw new OptimisticLockingFailureException("Budget detail project version does not match");
        }
        BudgetModelVersion beforeModel = BudgetModelVersion.valueOf(stringValue(beforeRow, "model_version"));
        if (beforeModel == BudgetModelVersion.DETAIL && command.modelVersion() == BudgetModelVersion.LEGACY) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_MODEL_VERSION_MISMATCH");
        }
        if (beforeModel == BudgetModelVersion.LEGACY && command.modelVersion() == BudgetModelVersion.LEGACY) {
            if (!command.contractDetails().isEmpty()) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_MODEL_VERSION_MISMATCH");
            }
            validationService.validateProject(year, command);
            return updateLegacyProjectFields(year, command, principal);
        }
        if (command.modelVersion() != BudgetModelVersion.DETAIL) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_MODEL_VERSION_MISMATCH");
        }
        boolean converting = beforeModel == BudgetModelVersion.LEGACY;
        validationService.validateProject(year, command);

        Map<UUID, Map<String, Object>> lockedRows = new HashMap<>();
        for (Map<String, Object> row : budgetMapper.lockContractDetailsByProjectId(command.id().toString())) {
            lockedRows.put(UUID.fromString(stringValue(row, "id")), row);
        }
        recheckSubmittedDetailIdentities(command, preReadIdentities, lockedRows);
        rejectProtectedAllocationTargetChanges(year, command, lockedRows);
        BudgetProjectItem before = budgetApplicationService.loadItem(command.id(), principal.dataScope());
        List<PreparedDetail> details = prepareDetails(command.contractDetails());
        BudgetDetailFormula.FormulaResult formula = BudgetDetailFormula.calculate(
                mergeFormulaInputs(lockedRows, details));
        syncDetails(year, command.id(), details, lockedRows, principal);

        Map<String, Object> values = projectValues(year, command.id(), command, formula, principal);
        values.put("expectedVersion", command.version());
        values.put("legacyAnnualExpectedExpenditureCents", converting
                ? value(beforeRow, "annual_expected_expenditure_cents")
                : value(beforeRow, "legacy_annual_expected_expenditure_cents"));
        values.put("legacyProjectWriteOffCents", converting
                ? value(beforeRow, "write_off_amount_cents")
                : value(beforeRow, "legacy_project_write_off_cents"));
        if (budgetMapper.updateDetailProject(values) != 1) {
            throw new OptimisticLockingFailureException("Budget detail project changed while saving");
        }
        BudgetProjectItem after = budgetApplicationService.loadItem(command.id(), principal.dataScope());
        audit(principal, before, after, "UPDATED");
        return after;
    }

    private void rejectProtectedAllocationTargetChanges(
            int year,
            BudgetDetailProjectCommand project,
            Map<UUID, Map<String, Object>> lockedRows) {
        Map<UUID, BudgetContractDetailCommand> submitted = project.contractDetails().stream()
                .filter(detail -> detail.id() != null)
                .collect(java.util.stream.Collectors.toMap(BudgetContractDetailCommand::id, detail -> detail));
        for (Map.Entry<UUID, Map<String, Object>> entry : lockedRows.entrySet().stream()
                .sorted(Map.Entry.comparingByKey()).toList()) {
            BudgetContractDetailCommand next = submitted.get(entry.getKey());
            Map<String, Object> before = entry.getValue();
            boolean targetBecomesInvalid = !project.isActive()
                    || (next != null && (!next.isActive()
                    || !"PAID".equals(next.paymentStatusCode())
                    || next.contractFiscalYear() != intValue(before, "contract_fiscal_year")
                    || !next.contractId().toString().equals(stringValue(before, "contract_id"))));
            if (targetBecomesInvalid && !budgetMapper.lockActiveAllocationsByContractDetail(
                    year, entry.getKey().toString()).isEmpty()) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "BUDGET_DETAIL_HAS_ACTIVE_ALLOCATIONS");
            }
        }
    }

    private BudgetProjectItem updateLegacyProjectFields(
            int year, BudgetDetailProjectCommand command, IamPrincipal principal) {
        BudgetProjectItem before = budgetApplicationService.loadItem(command.id(), principal.dataScope());
        BudgetDetailFormula.FormulaResult unusedFormula = BudgetDetailFormula.calculate(List.of());
        Map<String, Object> values = projectValues(year, command.id(), command, unusedFormula, principal);
        values.put("quarterOneTotalCents", money(command.quarterOneTotalCents()));
        values.put("quarterTwoTotalCents", money(command.quarterTwoTotalCents()));
        values.put("quarterThreeTotalCents", money(command.quarterThreeTotalCents()));
        values.put("quarterFourTotalCents", money(command.quarterFourTotalCents()));
        values.put("expectedVersion", command.version());
        if (budgetMapper.updateLegacyProjectFields(values) != 1) {
            throw new OptimisticLockingFailureException("Legacy budget project changed while saving detail fields");
        }
        BudgetProjectItem after = budgetApplicationService.loadItem(command.id(), principal.dataScope());
        audit(principal, before, after, "UPDATED");
        return after;
    }

    private void recheckSubmittedDetailIdentities(
            BudgetDetailProjectCommand project,
            Map<UUID, ExistingDetailIdentity> preReadIdentities,
            Map<UUID, Map<String, Object>> lockedRows) {
        for (BudgetContractDetailCommand detail : project.contractDetails()) {
            if (detail.id() == null) continue;
            ExistingDetailIdentity preRead = preReadIdentities.get(detail.id());
            Map<String, Object> locked = lockedRows.get(detail.id());
            if (preRead == null || locked == null || !preRead.equals(identity(locked))) {
                throw new OptimisticLockingFailureException("Budget contract detail identity changed while saving");
            }
            if (longValue(locked, "version") != detail.version()) {
                throw new OptimisticLockingFailureException("Budget contract detail version does not match");
            }
        }
    }

    private void syncDetails(
            int year,
            UUID projectId,
            List<PreparedDetail> details,
            Map<UUID, Map<String, Object>> lockedRows,
            IamPrincipal principal) {
        for (PreparedDetail detail : details.stream()
                .sorted(Comparator.comparing(prepared -> prepared.id().toString())).toList()) {
            Map<String, Object> values = detailValues(year, projectId, detail, principal);
            if (detail.command().id() == null) {
                budgetMapper.insertContractDetail(values);
                continue;
            }
            values.put("expectedVersion", detail.command().version());
            if (budgetMapper.updateContractDetail(values) != 1) {
                throw new OptimisticLockingFailureException("Budget contract detail changed while saving");
            }
        }
    }

    /**
     * Detail commands are a delta. Formula inputs, however, represent the final aggregate after
     * applying that delta to every locked child; omitted children must remain financially active.
     */
    private List<BudgetContractDetailCommand> mergeFormulaInputs(
            Map<UUID, Map<String, Object>> lockedRows,
            List<PreparedDetail> submitted) {
        Map<UUID, BudgetContractDetailCommand> merged = new HashMap<>();
        for (Map.Entry<UUID, Map<String, Object>> entry : lockedRows.entrySet()) {
            Map<String, Object> row = entry.getValue();
            merged.put(entry.getKey(), new BudgetContractDetailCommand(
                    entry.getKey(), longValue(row, "version"), intValue(row, "contract_fiscal_year"),
                    UUID.fromString(stringValue(row, "contract_id")), stringValue(row, "payment_status_code"),
                    null, moneyValue(row, "payment_amount_cents"), null, moneyValue(row, "write_off_amount_cents"),
                    null, null, boolValue(row, "active")));
        }
        for (PreparedDetail detail : submitted) {
            merged.put(detail.id(), detail.formulaInput());
        }
        return merged.values().stream()
                .sorted(Comparator.comparing(detail -> detail.id().toString()))
                .toList();
    }

    private List<PreparedDetail> prepareDetails(List<BudgetContractDetailCommand> commands) {
        List<PreparedDetail> prepared = new ArrayList<>(commands.size());
        for (BudgetContractDetailCommand command : commands) {
            UUID id = command.id() == null ? UUID.randomUUID() : command.id();
            BudgetContractDetailCommand formulaInput = new BudgetContractDetailCommand(
                    id, command.version() == null ? 0L : command.version(), command.contractFiscalYear(),
                    command.contractId(), command.paymentStatusCode(), command.paymentDate(),
                    command.paymentAmountCents(), command.taxAmountCents(), command.writeOffAmountCents(),
                    command.writeOffDate(), command.executionRemarks(), command.active());
            prepared.add(new PreparedDetail(id, command, formulaInput));
        }
        return List.copyOf(prepared);
    }

    private Map<String, Object> projectValues(
            int year,
            UUID id,
            BudgetDetailProjectCommand command,
            BudgetDetailFormula.FormulaResult formula,
            IamPrincipal principal) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", id.toString());
        values.put("year", year);
        values.put("modelVersion", BudgetModelVersion.DETAIL.name());
        values.put("projectName", command.projectName().trim());
        values.put("projectContent", command.projectContent());
        values.put("techInvestmentType", command.techInvestmentType());
        values.put("primaryCategoryCode", command.primaryCategoryCode());
        values.put("secondaryCategoryCode", command.secondaryCategoryCode());
        values.put("itCategoryCode", command.itCategoryCode());
        values.put("stockStatusCode", command.stockStatusCode());
        values.put("previousYearExecutedCents", money(command.previousYearExecutedCents()));
        values.put("projectAmountCents", money(command.projectAmountCents()));
        values.put("approvalAmountCents", money(command.approvalAmountCents()));
        values.put("annualExpectedExpenditureCents", quarterSumCents(command).value());
        values.put("quarterOneTotalCents", moneyOrZero(command.quarterOneTotalCents()));
        values.put("quarterTwoTotalCents", moneyOrZero(command.quarterTwoTotalCents()));
        values.put("quarterThreeTotalCents", moneyOrZero(command.quarterThreeTotalCents()));
        values.put("quarterFourTotalCents", moneyOrZero(command.quarterFourTotalCents()));
        values.put("budgetAmountDescription", command.budgetAmountDescription());
        values.put("fixedAssetBudgetExcludingTaxCents", money(command.fixedAssetBudgetExcludingTaxCents()));
        values.put("fixedAssetBudgetDescription", command.fixedAssetBudgetDescription());
        values.put("fixedAssetExecutedCents", money(command.fixedAssetExecutedCents()));
        values.put("remarks", command.remarks());
        values.put("active", command.isActive());
        values.put("departmentId", uuid(command.departmentId()));
        values.put("businessGroupId", uuid(command.businessGroupId()));
        values.put("businessGroupName", command.businessGroupName());
        values.put("ownerId", uuid(command.ownerId()));
        values.put("ownerName", command.ownerName());
        values.put("actorId", principal.userId().toString());
        return values;
    }

    /** 本年度预计支出 = 一季度 + 二季度 + 三季度 + 四季度；空白季度按 0 处理（List.of 不接受 null）。 */
    private static MoneyCents quarterSumCents(BudgetDetailProjectCommand command) {
        long sum = 0;
        try {
            for (MoneyCents value : java.util.Arrays.asList(command.quarterOneTotalCents(), command.quarterTwoTotalCents(),
                    command.quarterThreeTotalCents(), command.quarterFourTotalCents())) {
                sum = Math.addExact(sum, value == null ? 0 : value.value());
            }
        } catch (ArithmeticException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_AMOUNT_OUT_OF_RANGE");
        }
        return MoneyCents.of(sum);
    }

    private Map<String, Object> detailValues(
            int year, UUID projectId, PreparedDetail prepared, IamPrincipal principal) {
        BudgetContractDetailCommand command = prepared.command();
        Map<String, Object> values = new HashMap<>();
        values.put("id", prepared.id().toString());
        values.put("year", year);
        values.put("projectId", projectId.toString());
        values.put("contractFiscalYear", command.contractFiscalYear());
        values.put("contractId", command.contractId().toString());
        values.put("paymentStatusCode", command.paymentStatusCode());
        values.put("paymentDate", command.paymentDate());
        values.put("paymentAmountCents", money(command.paymentAmountCents()));
        values.put("taxAmountCents", money(command.taxAmountCents()));
        values.put("writeOffAmountCents", money(command.writeOffAmountCents()));
        values.put("writeOffDate", command.writeOffDate());
        values.put("executionRemarks", command.executionRemarks());
        values.put("active", command.isActive());
        values.put("actorId", principal.userId().toString());
        return values;
    }

    private void audit(IamPrincipal principal, Object before, BudgetProjectItem after, String action) {
        String beforeText = before == null ? "" : objectMapper.valueToTree(before).toString();
        String afterText = objectMapper.valueToTree(after).toString();
        auditWriter.record(new AuditCommand(requestId(), principal.userId().toString(), "budget_project",
                after.id().toString(), action, "SUCCESS", before == null ? null : objectMapper.valueToTree(before),
                objectMapper.valueToTree(after), objectMapper.createObjectNode(), AuditDigest.sha256(beforeText),
                AuditDigest.sha256(afterText)));
    }

    private void auditFailure(
            IamPrincipal principal, BudgetDetailBatchSaveCommand command, RuntimeException exception) {
        BudgetDetailProjectCommand item = command.items().isEmpty() ? null : command.items().getFirst();
        String errorCode = exception instanceof BusinessException businessException
                ? businessException.code() : "WRITE_REJECTED";
        try {
            writeFailureAuditor.record(requestId(), principal.userId().toString(), "budget_project",
                    item == null || item.id() == null ? "batch" : item.id().toString(),
                    "DETAIL_BATCH_SAVE", errorCode, command.requestHash().value());
        } catch (RuntimeException auditException) {
            LOGGER.warn("Failed-write audit unavailable: entityType=budget_project errorCode={} auditFailure={}",
                    errorCode, auditException.getClass().getSimpleName());
        }
    }

    private static void assertMutationLimit(BudgetDetailBatchSaveCommand command) {
        if (command.items().isEmpty() || BatchMutationLimits.exceedsRootLimit(command.items().size())
                || BatchMutationLimits.exceedsEditableCellLimit(command.submittedEditableCellCount())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BATCH_MUTATION_LIMIT_EXCEEDED");
        }
    }

    private static void validateBatchIdentity(List<BudgetDetailProjectCommand> commands) {
        Set<UUID> projectIds = new HashSet<>();
        Set<UUID> detailIds = new HashSet<>();
        for (BudgetDetailProjectCommand command : commands) {
            if (command.id() != null && !projectIds.add(command.id())) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DUPLICATE_BUDGET_PROJECT_IN_BATCH");
            }
            for (BudgetContractDetailCommand detail : command.contractDetails()) {
                if (detail.id() != null && !detailIds.add(detail.id())) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DUPLICATE_BUDGET_CONTRACT_DETAIL");
                }
            }
        }
    }

    private static DataScopeResource resource(BudgetDetailProjectCommand command) {
        return new DataScopeResource(command.departmentId(), command.businessGroupId(), command.ownerId());
    }

    private static DataScopeResource resource(Map<String, Object> row) {
        return new DataScopeResource(uuidValue(row, "department_id"), uuidValue(row, "business_group_id"),
                uuidValue(row, "owner_id"));
    }

    private String requestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
            if (value instanceof String id) return id;
        }
        return "budget-detail";
    }

    private static Long money(MoneyCents value) {
        return value == null ? null : value.value();
    }

    private static long moneyOrZero(MoneyCents value) {
        return value == null ? 0L : value.value();
    }

    private static MoneyCents moneyValue(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return value == null ? null : MoneyCents.of(((Number) value).longValue());
    }

    private static String uuid(UUID value) {
        return value == null ? null : value.toString();
    }

    private static Object value(Map<String, Object> row, String key) {
        Object direct = row.get(key);
        if (direct != null || row.containsKey(key)) return direct;
        return row.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(key))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    private static String stringValue(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return value == null ? null : value.toString();
    }

    private static int intValue(Map<String, Object> row, String key) {
        return ((Number) value(row, key)).intValue();
    }

    private static long longValue(Map<String, Object> row, String key) {
        return ((Number) value(row, key)).longValue();
    }

    private static boolean boolValue(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return value instanceof Boolean bool ? bool : ((Number) value).intValue() != 0;
    }

    private static UUID uuidValue(Map<String, Object> row, String key) {
        String value = stringValue(row, key);
        return value == null ? null : UUID.fromString(value);
    }

    private static ExistingDetailIdentity identity(Map<String, Object> row) {
        return new ExistingDetailIdentity(
                UUID.fromString(stringValue(row, "id")),
                UUID.fromString(stringValue(row, "budget_project_id")),
                intValue(row, "contract_fiscal_year"),
                UUID.fromString(stringValue(row, "contract_id")),
                boolValue(row, "active"));
    }

    private record ContractKey(int year, UUID id) {
    }

    private record ExistingDetailIdentity(
            UUID id, UUID projectId, int contractFiscalYear, UUID contractId, boolean active) {
    }

    private record PreparedDetail(
            UUID id, BudgetContractDetailCommand command, BudgetContractDetailCommand formulaInput) {
    }
}

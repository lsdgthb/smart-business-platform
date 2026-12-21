package com.smartbusiness.platform.budget.application;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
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
import com.smartbusiness.platform.budget.infrastructure.BudgetQueryParameters;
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
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.iam.authorization.DataScopeResource;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.year.FiscalYearService;
import jakarta.servlet.http.HttpServletRequest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Owns budget aggregate persistence, consistency warnings, and project-boundary read projections. */
@Service
public class BudgetApplicationService {

    public static final String BUDGET_VIEW = "BUDGET_VIEW";
    public static final String BUDGET_EDIT = "BUDGET_EDIT";
    private static final Route BATCH_SAVE_ROUTE = new Route("/api/v1/budget-years/{year}/projects/batch-save");
    private static final Logger LOGGER = LoggerFactory.getLogger(BudgetApplicationService.class);

    private final BudgetMapper budgetMapper;
    private final BudgetContractDisplayResolver contractDisplayResolver;
    private final BudgetValidationService validationService;
    private final FiscalYearService fiscalYearService;
    private final AuthorizationGuard authorizationGuard;
    private final IdempotencyService idempotencyService;
    private final AuditWriter auditWriter;
    private final WriteFailureAuditor writeFailureAuditor;
    private final ObjectMapper objectMapper;

    public BudgetApplicationService(
            BudgetMapper budgetMapper,
            BudgetContractDisplayResolver contractDisplayResolver,
            BudgetValidationService validationService,
            FiscalYearService fiscalYearService,
            AuthorizationGuard authorizationGuard,
            IdempotencyService idempotencyService,
            AuditWriter auditWriter,
            WriteFailureAuditor writeFailureAuditor,
            ObjectMapper objectMapper) {
        this.budgetMapper = budgetMapper;
        this.contractDisplayResolver = contractDisplayResolver;
        this.validationService = validationService;
        this.fiscalYearService = fiscalYearService;
        this.authorizationGuard = authorizationGuard;
        this.idempotencyService = idempotencyService;
        this.auditWriter = auditWriter;
        this.writeFailureAuditor = writeFailureAuditor;
        this.objectMapper = objectMapper;
    }

    /** Saves a bounded set of whole project aggregates once, under the authenticated server actor. */
    @Transactional
    public BudgetBatchSaveResponse batchSave(BudgetBatchSaveCommand command, Actor actor) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        try {
            if (!principal.userId().toString().equals(actor.id())) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "ACTOR_MISMATCH");
            }
            assertMutationLimit(command.items(), command.submittedEditableCellCount());
            validateBatchIdentity(command.items());
            return idempotencyService.execute(actor, BATCH_SAVE_ROUTE, command.idempotencyKey(), command.requestHash(),
                    new TypeReference<BudgetBatchSaveResponse>() { }, () -> saveBatch(command, principal));
        } catch (RuntimeException exception) {
            auditFailure(principal, command, exception);
            throw exception;
        }
    }

    /** Returns a bounded seek page whose top-level unit is a complete project aggregate. */
    public BudgetProjectPage query(int year, int requestedLimit, String encodedCursor) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizationGuard.requirePermission(BUDGET_VIEW);
        if (requestedLimit < 1 || requestedLimit > 100) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_QUERY_NOT_ALLOWED");
        }
        Cursor cursor = decodeCursor(encodedCursor, year, principal);
        List<Map<String, Object>> rows = budgetMapper.selectVisibleProjects(BudgetQueryParameters.of(
                year, requestedLimit + 1, cursor == null ? null : cursor.projectName(),
                cursor == null ? null : cursor.projectId(), principal.dataScope()));
        boolean hasNext = rows.size() > requestedLimit;
        List<Map<String, Object>> pageRows = hasNext ? rows.subList(0, requestedLimit) : rows;
        String nextCursor = hasNext && !pageRows.isEmpty() ? encodeCursor(pageRows.getLast(), year, principal) : null;
        return new BudgetProjectPage(toItems(pageRows, principal.dataScope()),
                new BudgetProjectPage.Page(requestedLimit, nextCursor, hasNext));
    }

    private Cursor decodeCursor(String encoded, int expectedYear, IamPrincipal principal) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            if (encoded.length() > 2_048) throw new IllegalArgumentException("cursor exceeds the maximum length");
            String[] encodedParts = encoded.split("\\.", -1);
            if (encodedParts.length != 2) throw new IllegalArgumentException("cursor has an invalid envelope");
            byte[] payload = Base64.getUrlDecoder().decode(encodedParts[0]);
            byte[] signature = Base64.getUrlDecoder().decode(encodedParts[1]);
            if (!MessageDigest.isEqual(signature, cursorSignature(payload, principal))) {
                throw new IllegalArgumentException("cursor signature is invalid");
            }
            String[] parts = new String(payload, StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 5
                    || !Integer.toString(expectedYear).equals(parts[0])
                    || !principal.userId().toString().equals(parts[1])
                    || !scopeFingerprint(principal).equals(parts[2])) {
                throw new IllegalArgumentException("cursor does not match the query");
            }
            String projectName = new String(Base64.getUrlDecoder().decode(parts[3]), StandardCharsets.UTF_8);
            UUID.fromString(parts[4]);
            return new Cursor(projectName, parts[4]);
        } catch (RuntimeException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_CURSOR_INVALID");
        }
    }

    private String encodeCursor(Map<String, Object> row, int year, IamPrincipal principal) {
        String payload = String.join("|", Integer.toString(year), principal.userId().toString(), scopeFingerprint(principal),
                Base64.getUrlEncoder().withoutPadding().encodeToString(stringValue(row, "project_name").getBytes(StandardCharsets.UTF_8)),
                stringValue(row, "id"));
        byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payloadBytes) + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(cursorSignature(payloadBytes, principal));
    }

    private byte[] cursorSignature(byte[] payload, IamPrincipal principal) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(principal.getPassword().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HmacSHA256 is unavailable", exception);
        }
    }

    private String scopeFingerprint(IamPrincipal principal) {
        var scope = principal.dataScope();
        String canonical = Boolean.toString(scope.isAll()) + "|"
                + scope.departmentIds().stream().map(Object::toString).sorted().reduce((left, right) -> left + "," + right).orElse("") + "|"
                + scope.businessGroupIds().stream().map(Object::toString).sorted().reduce((left, right) -> left + "," + right).orElse("") + "|"
                + scope.ownerIds().stream().map(Object::toString).sorted().reduce((left, right) -> left + "," + right).orElse("");
        return AuditDigest.sha256(canonical);
    }

    private BudgetBatchSaveResponse saveBatch(BudgetBatchSaveCommand command, IamPrincipal principal) {
        fiscalYearService.assertWritable(command.year());
        List<BudgetProjectCommand> ordered = command.items().stream().sorted(Comparator.comparing(this::lockKey)).toList();
        lockReferencedContracts(command.year(), ordered);
        lockExistingProjects(ordered);
        List<BudgetProjectItem> saved = new ArrayList<>();
        List<BudgetWarning> warnings = new ArrayList<>();
        for (BudgetProjectCommand project : command.items()) {
            BudgetProjectItem item = saveOne(command.year(), project, principal);
            saved.add(item);
            warningFor(item).ifPresent(warnings::add);
        }
        return new BudgetBatchSaveResponse(saved, warnings);
    }

    /** Acquires every submitted aggregate root in canonical order before preserving request order in the response. */
    private void lockExistingProjects(List<BudgetProjectCommand> projects) {
        projects.stream()
                .map(BudgetProjectCommand::id)
                .filter(Objects::nonNull)
                .map(UUID::toString)
                .sorted()
                .forEach(budgetMapper::lockProjectById);
    }

    /** Locks every normal-page contract reference globally before aggregate locks to keep batch order stable. */
    private void lockReferencedContracts(int year, List<BudgetProjectCommand> projects) {
        projects.stream()
                .flatMap(project -> project.monthlyDetails().stream())
                .sorted(Comparator.comparing((BudgetMonthlyDetailCommand detail) -> detail.contractId().toString())
                        .thenComparing(BudgetMonthlyDetailCommand::monthCode)
                        .thenComparing(detail -> detail.id() == null ? "" : detail.id().toString()))
                .forEach(detail -> validationService.validateMonthlyDetail(year, detail));
    }

    private BudgetProjectItem saveOne(int year, BudgetProjectCommand command, IamPrincipal principal) {
        if (command.id() == null) {
            authorizationGuard.requireWrite(BUDGET_EDIT, resource(command));
            validationService.validateProject(year, command);
            return create(year, command, principal);
        }
        Map<String, Object> before = budgetMapper.lockProjectById(command.id().toString());
        if (before == null || intValue(before, "fiscal_year") != year) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_PROJECT_NOT_FOUND");
        }
        authorizationGuard.requireWrite(BUDGET_EDIT, resource(before));
        authorizationGuard.requireWrite(BUDGET_EDIT, resource(command));
        if (BudgetModelVersion.DETAIL.name().equals(stringValue(before, "model_version"))) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_MODEL_VERSION_MISMATCH");
        }
        if (longValue(before, "version") != command.version()) {
            throw new OptimisticLockingFailureException("Budget project version does not match");
        }
        validationService.validateProject(year, command);
        Map<String, Object> values = projectValues(year, command, principal, command.id().toString());
        values.put("expectedVersion", command.version());
        if (budgetMapper.updateProject(values) != 1) {
            throw new OptimisticLockingFailureException("Budget project changed while saving");
        }
        syncMonthlyDetails(year, command.id(), command.monthlyDetails(), principal);
        BudgetProjectItem after = loadItem(command.id(), principal.dataScope());
        audit(principal, before, after, "UPDATED");
        return after;
    }

    private BudgetProjectItem create(int year, BudgetProjectCommand command, IamPrincipal principal) {
        UUID id = UUID.randomUUID();
        budgetMapper.insertProject(projectValues(year, command, principal, id.toString()));
        syncMonthlyDetails(year, id, command.monthlyDetails(), principal);
        BudgetProjectItem after = loadItem(id, principal.dataScope());
        audit(principal, null, after, "CREATED");
        return after;
    }

    private void syncMonthlyDetails(
            int year,
            UUID projectId,
            List<BudgetMonthlyDetailCommand> details,
            IamPrincipal principal) {
        Map<String, Map<String, Object>> existing = new HashMap<>();
        for (Map<String, Object> detail : budgetMapper.lockMonthlyDetailsByProjectId(projectId.toString())) {
            existing.put(stringValue(detail, "id"), detail);
        }
        Set<UUID> seen = new HashSet<>();
        for (BudgetMonthlyDetailCommand detail : details.stream().sorted(Comparator.comparing(this::detailLockKey)).toList()) {
            if (detail.id() != null && !seen.add(detail.id())) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DUPLICATE_BUDGET_MONTHLY_DETAIL");
            }
            String id = detail.id() == null ? UUID.randomUUID().toString() : detail.id().toString();
            Map<String, Object> values = monthlyDetailValues(year, projectId, detail, principal, id);
            if (detail.id() == null) {
                budgetMapper.insertMonthlyDetail(values);
                continue;
            }
            Map<String, Object> before = existing.get(id);
            if (before == null || !boolValue(before, "active")) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_MONTHLY_DETAIL_UNAVAILABLE");
            }
            values.put("expectedVersion", detail.version());
            if (budgetMapper.updateMonthlyDetail(values) != 1) {
                throw new OptimisticLockingFailureException("Budget monthly detail changed while saving");
            }
        }
    }

    private Map<String, Object> projectValues(int year, BudgetProjectCommand command, IamPrincipal principal, String id) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("year", year);
        values.put("projectName", command.projectName().trim());
        values.put("primaryCategoryCode", command.primaryCategoryCode());
        values.put("secondaryCategoryCode", command.secondaryCategoryCode());
        values.put("projectStartDate", command.projectStartDate());
        values.put("expectedAcceptanceDate", command.expectedAcceptanceDate());
        values.put("annualExpectedExpenditureCents", command.annualExpectedExpenditureCents().value());
        values.put("quarterOneTotalCents", command.quarterOneTotalOrZero().value());
        values.put("quarterTwoTotalCents", command.quarterTwoTotalOrZero().value());
        values.put("quarterThreeTotalCents", command.quarterThreeTotalOrZero().value());
        values.put("quarterFourTotalCents", command.quarterFourTotalOrZero().value());
        values.put("totalCents", nullableMoney(command.totalCents()));
        values.put("lastYearAccrualCents", nullableMoney(command.lastYearAccrualCents()));
        values.put("currentYearAccrualCents", nullableMoney(command.currentYearAccrualCents()));
        values.put("currentYearBudgetCents", nullableMoney(command.currentYearBudgetCents()));
        values.put("writeOffAmountCents", nullableMoney(command.writeOffAmountCents()));
        values.put("active", command.isActive());
        values.put("departmentId", uuid(command.departmentId()));
        values.put("businessGroupId", uuid(command.businessGroupId()));
        values.put("ownerId", uuid(command.ownerId()));
        values.put("actorId", principal.userId().toString());
        return values;
    }

    private Map<String, Object> monthlyDetailValues(
            int year,
            UUID projectId,
            BudgetMonthlyDetailCommand command,
            IamPrincipal principal,
            String id) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", id);
        values.put("year", year);
        values.put("projectId", projectId.toString());
        values.put("monthCode", command.monthCode());
        values.put("contractId", command.contractId().toString());
        values.put("plannedAmountCents", nullableMoney(command.plannedAmountCents()));
        values.put("active", command.isActive());
        values.put("actorId", principal.userId().toString());
        return values;
    }

    BudgetProjectItem loadItem(UUID id, DataScopeContext scope) {
        Map<String, Object> project = budgetMapper.findProjectById(id.toString());
        if (project == null) throw new IllegalStateException("Budget project disappeared after a write");
        return toItems(List.of(project), scope).getFirst();
    }

    private List<BudgetProjectItem> toItems(List<Map<String, Object>> rows, DataScopeContext scope) {
        if (rows.isEmpty()) return List.of();
        List<String> projectIds = rows.stream().map(row -> stringValue(row, "id")).toList();
        Map<String, List<BudgetMonthlyDetailItem>> monthlyDetailsByProject = new HashMap<>();
        for (Map<String, Object> detail : budgetMapper.selectMonthlyDetailsByProjectIds(projectIds)) {
            monthlyDetailsByProject.computeIfAbsent(stringValue(detail, "budget_project_id"), ignored -> new ArrayList<>())
                    .add(toMonthlyDetail(detail));
        }
        Map<String, List<Map<String, Object>>> contractRowsByProject = new HashMap<>();
        Set<BudgetContractDisplayResolver.ContractKey> contractKeys = new HashSet<>();
        for (Map<String, Object> detail : budgetMapper.selectContractDetailsByProjectIds(projectIds)) {
            contractRowsByProject.computeIfAbsent(stringValue(detail, "budget_project_id"), ignored -> new ArrayList<>())
                    .add(detail);
            contractKeys.add(new BudgetContractDisplayResolver.ContractKey(
                    intValue(detail, "contract_fiscal_year"), UUID.fromString(stringValue(detail, "contract_id"))));
        }
        Map<BudgetContractDisplayResolver.ContractKey, BudgetContractDisplayResolver.ContractDisplay> displays =
                contractDisplayResolver.resolve(contractKeys, scope);
        int year = intValue(rows.getFirst(), "fiscal_year");
        Map<String, MoneyCents> allocations = new HashMap<>();
        for (Map<String, Object> summary : budgetMapper.selectPaymentSummaries(year, projectIds)) {
            allocations.put(stringValue(summary, "budget_project_id"), cents(summary, "allocated_payment_cents"));
        }
        return rows.stream().map(row -> {
            String projectId = stringValue(row, "id");
            List<BudgetMonthlyDetailItem> monthly = monthlyDetailsByProject.getOrDefault(projectId, List.of());
            return new BudgetProjectItem(
                    UUID.fromString(projectId), intValue(row, "fiscal_year"),
                    BudgetModelVersion.valueOf(stringValue(row, "model_version")), stringValue(row, "project_name"),
                    stringValue(row, "project_content"), stringValue(row, "tech_investment_type"),
                    stringValue(row, "primary_category_code"), stringValue(row, "secondary_category_code"),
                    stringValue(row, "it_category_code"), stringValue(row, "stock_status_code"),
                    localDate(row, "project_start_date"), localDate(row, "expected_acceptance_date"),
                    cents(row, "previous_year_executed_cents"), cents(row, "project_amount_cents"),
                    cents(row, "approval_amount_cents"), cents(row, "annual_expected_expenditure_cents"),
                    cents(row, "quarter_one_total_cents"), cents(row, "quarter_two_total_cents"),
                    cents(row, "quarter_three_total_cents"), cents(row, "quarter_four_total_cents"),
                    cents(row, "total_cents"), cents(row, "last_year_accrual_cents"), cents(row, "current_year_accrual_cents"),
                    cents(row, "current_year_budget_cents"), cents(row, "write_off_amount_cents"),
                    stringValue(row, "budget_amount_description"), cents(row, "fixed_asset_budget_excluding_tax_cents"),
                    stringValue(row, "fixed_asset_budget_description"), cents(row, "fixed_asset_executed_cents"),
                    stringValue(row, "remarks"), cents(row, "legacy_annual_expected_expenditure_cents"),
                    cents(row, "legacy_project_write_off_cents"), boolValue(row, "active"), longValue(row, "version"),
                    uuidValue(row, "department_id"), uuidValue(row, "business_group_id"),
                    stringValue(row, "business_group_name"), uuidValue(row, "owner_id"), stringValue(row, "owner_name"),
                    toContractDetails(contractRowsByProject.getOrDefault(projectId, List.of()), displays),
                    monthly, monthly,
                    new BudgetPaymentSummary(allocations.getOrDefault(projectId, MoneyCents.of(0))));
        }).toList();
    }

    private List<BudgetContractDetailItem> toContractDetails(
            List<Map<String, Object>> rows,
            Map<BudgetContractDisplayResolver.ContractKey, BudgetContractDisplayResolver.ContractDisplay> displays) {
        List<BudgetContractDetailCommand> formulaInputs = rows.stream().map(row -> new BudgetContractDetailCommand(
                UUID.fromString(stringValue(row, "id")), longValue(row, "version"),
                intValue(row, "contract_fiscal_year"), UUID.fromString(stringValue(row, "contract_id")),
                stringValue(row, "payment_status_code"), localDate(row, "payment_date"),
                cents(row, "payment_amount_cents"), cents(row, "tax_amount_cents"), cents(row, "write_off_amount_cents"),
                localDate(row, "write_off_date"), stringValue(row, "execution_remarks"), boolValue(row, "active")))
                .toList();
        BudgetDetailFormula.FormulaResult formula = BudgetDetailFormula.calculate(formulaInputs);
        List<BudgetContractDetailItem> items = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            UUID id = UUID.fromString(stringValue(row, "id"));
            BudgetContractDisplayResolver.ContractKey key = new BudgetContractDisplayResolver.ContractKey(
                    intValue(row, "contract_fiscal_year"), UUID.fromString(stringValue(row, "contract_id")));
            BudgetContractDisplayResolver.ContractDisplay display = displays.get(key);
            MoneyCents payment = cents(row, "payment_amount_cents");
            MoneyCents tax = cents(row, "tax_amount_cents");
            MoneyCents excludingTax = payment == null ? null
                    : MoneyCents.of(payment.value() - (tax == null ? 0 : tax.value()));
            items.add(new BudgetContractDetailItem(id, longValue(row, "version"), key.fiscalYear(), key.contractId(),
                    stringValue(row, "payment_status_code"), localDate(row, "payment_date"),
                    payment, tax, excludingTax, cents(row, "write_off_amount_cents"),
                    localDate(row, "write_off_date"), formula.includedFor(id), stringValue(row, "execution_remarks"),
                    boolValue(row, "active"), display.status(), display.contractNumber(), display.contractName()));
        }
        return List.copyOf(items);
    }

    private BudgetMonthlyDetailItem toMonthlyDetail(Map<String, Object> row) {
        return new BudgetMonthlyDetailItem(UUID.fromString(stringValue(row, "id")), longValue(row, "version"),
                stringValue(row, "month_code"), UUID.fromString(stringValue(row, "contract_id")),
                cents(row, "planned_amount_cents"), boolValue(row, "active"));
    }

    java.util.Optional<BudgetWarning> warningFor(BudgetProjectItem item) {
        BigInteger quarters = BigInteger.valueOf(item.quarterOneTotalCents().value())
                .add(BigInteger.valueOf(item.quarterTwoTotalCents().value()))
                .add(BigInteger.valueOf(item.quarterThreeTotalCents().value()))
                .add(BigInteger.valueOf(item.quarterFourTotalCents().value()));
        if (!quarters.equals(BigInteger.valueOf(item.annualExpectedExpenditureCents().value()))) {
            return java.util.Optional.of(new BudgetWarning("QUARTER_TOTAL_MISMATCH",
                    "Quarterly total does not match annual expected expenditure.", item.id()));
        }
        return java.util.Optional.empty();
    }

    /** Applies the HTTP transport's exact submitted-property count before persistence. */
    private static void assertMutationLimit(List<BudgetProjectCommand> commands, long submittedEditableCellCount) {
        if (commands == null || commands.isEmpty() || BatchMutationLimits.exceedsRootLimit(commands.size())
                || BatchMutationLimits.exceedsEditableCellLimit(submittedEditableCellCount)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BATCH_MUTATION_LIMIT_EXCEEDED");
        }
    }

    private void auditFailure(IamPrincipal principal, BudgetBatchSaveCommand command, RuntimeException exception) {
        BudgetProjectCommand item = command.items().isEmpty() ? null : command.items().getFirst();
        String errorCode = exception instanceof BusinessException businessException
                ? businessException.code()
                : exception instanceof OptimisticLockingFailureException ? "OPTIMISTIC_LOCK_CONFLICT" : "WRITE_REJECTED";
        try {
            writeFailureAuditor.record(requestId(), principal.userId().toString(), "budget_project",
                    item == null || item.id() == null ? "batch" : item.id().toString(), "BATCH_SAVE", errorCode,
                    command.requestHash().value());
        } catch (RuntimeException auditException) {
            LOGGER.warn("Failed-write audit unavailable: entityType=budget_project errorCode={} auditFailure={}",
                    errorCode, auditException.getClass().getSimpleName());
        }
    }

    private void validateBatchIdentity(List<BudgetProjectCommand> commands) {
        Set<UUID> ids = new HashSet<>();
        for (BudgetProjectCommand command : commands) {
            if (command.id() != null && !ids.add(command.id())) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DUPLICATE_BUDGET_PROJECT_IN_BATCH");
            }
        }
    }

    private String lockKey(BudgetProjectCommand command) {
        return command.id() == null ? "1:" + command.projectName().trim() : "0:" + command.id();
    }

    private String detailLockKey(BudgetMonthlyDetailCommand detail) {
        return detail.id() == null ? "1:" + detail.contractId() + ':' + detail.monthCode() : "0:" + detail.id();
    }

    private DataScopeResource resource(BudgetProjectCommand command) {
        return new DataScopeResource(command.departmentId(), command.businessGroupId(), command.ownerId());
    }

    private DataScopeResource resource(Map<String, Object> row) {
        return new DataScopeResource(uuidValue(row, "department_id"), uuidValue(row, "business_group_id"), uuidValue(row, "owner_id"));
    }

    private void audit(IamPrincipal principal, Object before, BudgetProjectItem after, String action) {
        String beforeText = before == null ? "" : objectMapper.valueToTree(before).toString();
        String afterText = objectMapper.valueToTree(after).toString();
        auditWriter.record(new AuditCommand(requestId(), principal.userId().toString(), "budget_project", after.id().toString(), action,
                "SUCCESS", before == null ? null : objectMapper.valueToTree(before), objectMapper.valueToTree(after),
                objectMapper.createObjectNode(), AuditDigest.sha256(beforeText), AuditDigest.sha256(afterText)));
    }

    private String requestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
            if (value instanceof String id) return id;
        }
        return "budget";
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

    private static LocalDate localDate(Map<String, Object> row, String key) {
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

    private static Object nullableMoney(MoneyCents amount) {
        return amount == null ? null : amount.value();
    }

    private static String uuid(UUID value) {
        return value == null ? null : value.toString();
    }

    private static UUID uuidValue(Map<String, Object> row, String key) {
        String value = stringValue(row, key);
        return value == null ? null : UUID.fromString(value);
    }

    private record Cursor(String projectName, String projectId) {
    }
}

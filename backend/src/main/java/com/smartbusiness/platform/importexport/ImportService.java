package com.smartbusiness.platform.importexport;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartbusiness.platform.budget.application.BudgetApplicationService;
import com.smartbusiness.platform.budget.application.BudgetBatchSaveCommand;
import com.smartbusiness.platform.budget.application.BudgetContractDetailCommand;
import com.smartbusiness.platform.budget.application.BudgetDetailApplicationService;
import com.smartbusiness.platform.budget.application.BudgetDetailBatchSaveCommand;
import com.smartbusiness.platform.budget.application.BudgetDetailProjectCommand;
import com.smartbusiness.platform.budget.application.BudgetModelVersion;
import com.smartbusiness.platform.budget.application.BudgetMonthlyDetailCommand;
import com.smartbusiness.platform.budget.application.BudgetProjectCommand;
import com.smartbusiness.platform.common.api.BatchMutationLimits;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.common.money.MoneyUnit;
import com.smartbusiness.platform.contract.application.ContractApplicationService;
import com.smartbusiness.platform.contract.application.ContractBatchSaveCommand;
import com.smartbusiness.platform.contract.application.ContractExecutionLineCommand;
import com.smartbusiness.platform.contract.application.ContractUpsertCommand;
import com.smartbusiness.platform.contract.domain.ContractClauseTerms;
import com.smartbusiness.platform.contract.domain.ContractMainDetails;
import com.smartbusiness.platform.contract.domain.ContractNumber;
import com.smartbusiness.platform.dictionary.DictionaryItem;
import com.smartbusiness.platform.dictionary.DictionaryResolver;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.importexport.ImportModels.Error;
import com.smartbusiness.platform.importexport.ImportModels.Job;
import com.smartbusiness.platform.importexport.ImportModels.Preview;
import com.smartbusiness.platform.importexport.ImportModels.StagingRow;
import com.smartbusiness.platform.importexport.ImportModels.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/** Owns the hard boundary between untrusted spreadsheet cells and trusted domain write commands. */
@Service
public class ImportService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ImportService.class);
    private static final String XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final int MAX_ROOTS = BatchMutationLimits.MAX_ROOTS;

    private final ImportJobRepository repository;
    private final XlsxCodec codec;
    private final AuthorizationGuard guard;
    private final BudgetApplicationService budgets;
    private final BudgetDetailApplicationService budgetDetails;
    private final ContractApplicationService contracts;
    private final ImportValidationLockProbe validationLockProbe;
    private final TransactionTemplate preflightTransactions;
    private final DictionaryResolver dictionaries;
    private final JdbcTemplate jdbc;

    public ImportService(
            ImportJobRepository repository,
            AuthorizationGuard guard,
            BudgetApplicationService budgets,
            BudgetDetailApplicationService budgetDetails,
            ContractApplicationService contracts,
            ImportValidationLockProbe validationLockProbe,
            DictionaryResolver dictionaries,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.codec = new XlsxCodec();
        this.guard = guard;
        this.budgets = budgets;
        this.budgetDetails = budgetDetails;
        this.contracts = contracts;
        this.validationLockProbe = validationLockProbe;
        this.dictionaries = dictionaries;
        this.jdbc = jdbc;
        this.preflightTransactions = new TransactionTemplate(transactionManager);
        this.preflightTransactions.setPropagationBehavior(org.springframework.transaction.annotation.Propagation.REQUIRES_NEW.value());
    }

    /** 一次校验期间可用的解析上下文：年度、是否中文标签模式，以及按本次调用惰性建立的索引。 */
    record Context(int year, boolean labelMode, Labels labels, ContractRefs contractRefs) { }

    /** 一行工作簿数据在转换后携带它的实际 Excel 行号。 */
    public record StagedCell(int rowNumber, Map<String, String> values) { }

    private record Staged(ImportTemplate template, List<StagedCell> cells) { }

    /**
     * 两种布局共用一个入口：带信封首格的旧模板按内部列名解析，其余按当前中文表头模板解析。
     */
    private Staged parseStaged(byte[] bytes, ImportTemplate.Module module) {
        List<List<String>> rows = codec.readRaw(new ByteArrayInputStream(bytes));
        if (codec.hasEnvelope(rows)) {
            XlsxCodec.ParsedWorkbook workbook = codec.readEnvelope(rows, module);
            List<StagedCell> cells = new ArrayList<>();
            for (int index = 0; index < workbook.rows().size(); index++) {
                cells.add(new StagedCell(index + 4, toMap(workbook.template(), workbook.rows().get(index))));
            }
            return new Staged(workbook.template(), cells);
        }
        BusinessImportLayout layout = BusinessImportLayout.of(module);
        if (rows.isEmpty()) throw new ImportRejectedException("TEMPLATE_HEADER_MISMATCH");
        Map<String, Integer> positions = layout.indexOf(rows.getFirst());
        return new Staged(layout.template(), layout.stage(rows.subList(1, rows.size()), positions, 2));
    }

    /** 字典「中文标签 → 代码」索引，只在一次校验内存在，避免跨请求缓存字典变更。 */
    private final class Labels {
        private final Map<String, Map<String, String>> byType = new HashMap<>();

        String code(String type, String label) {
            return index(type).get(label.trim());
        }

        private Map<String, String> index(String type) {
            return byType.computeIfAbsent(type, ignored -> {
                Map<String, String> mapping = new HashMap<>();
                for (DictionaryItem item : dictionaries.allItems(type)) {
                    if (item.labelRaw() != null && !item.labelRaw().isBlank()) mapping.putIfAbsent(item.labelRaw().trim(), item.code());
                }
                return Map.copyOf(mapping);
            });
        }
    }

    /** 预算明细里“合同编号 → 合同 id”的解析结果，同样只在一次校验内缓存。 */
    private final class ContractRefs {
        private final Map<String, UUID> byNumber = new HashMap<>();
        private final Map<String, Boolean> missing = new HashMap<>();

        UUID id(int year, String contractNumber) {
            String normalized = com.smartbusiness.platform.contract.domain.ContractNumber.normalize(contractNumber);
            String key = year + "|" + normalized;
            UUID cached = byNumber.get(key);
            if (cached != null) return cached;
            List<String> ids = jdbc.queryForList("SELECT id FROM contract WHERE fiscal_year = ? AND contract_number_normalized = ? AND active = TRUE",
                    String.class, year, normalized);
            if (ids.size() != 1) {
                missing.put(key, Boolean.TRUE);
                return null;
            }
            UUID resolved = UUID.fromString(ids.getFirst());
            byNumber.put(key, resolved);
            return resolved;
        }
    }

    /** Stages cells only; no business table write is reachable from this operation. */
    @Transactional
    public Job upload(ImportTemplate.Module module, int year, MultipartFile file) {
        IamPrincipal principal = guard.requireAuthenticated();
        guard.requirePermission(permission(module, true));
        if (file == null || file.isEmpty() || !XLSX_MIME.equals(file.getContentType())) {
            throw new BusinessException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "XLSX_MIME_REQUIRED");
        }
        if (file.getSize() > XlsxCodec.MAX_UPLOAD_BYTES) throw new BusinessException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_SIZE_EXCEEDED");
        try {
            byte[] bytes = file.getBytes();
            UUID id = UUID.randomUUID();
            boolean created = false;
            try {
                Staged staged = parseStaged(bytes, module);
                ImportTemplate template = staged.template();
                repository.create(id, principal.userId().value(), template, year, sha256(bytes));
                created = true;
                List<StagingRow> rows = new ArrayList<>();
                for (StagedCell cell : staged.cells()) {
                    rows.add(new StagingRow(cell.rowNumber(), cell.values(), AuditDigest.sha256(canonical(cell.values()))));
                }
                repository.addRows(id, rows);
            } catch (ImportRejectedException rejected) {
                if (!created) {
                    repository.create(id, principal.userId().value(), ImportTemplate.forModule(module), year, sha256(bytes));
                }
                List<Error> errors = List.of(new Error(0, null, rejected.code(), "工作簿不符合受控导入模板或安全限制。"));
                repository.replaceErrors(id, errors);
                repository.updateCounts(id, Status.INVALID, 0, 0, 1, rejected.code());
            }
            return requireOwned(id, principal).job();
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "UPLOAD_UNREADABLE");
        }
    }

    /** Performs row materialization and rolls every domain preflight transaction back. */
    @Transactional
    public Job validate(UUID id) {
        IamPrincipal principal = guard.requireAuthenticated();
        ImportJobRepository.StoredJob stored = requireOwnedForConfirmation(id, principal);
        Job job = stored.job();
        if (job.status() == Status.CONFIRMED) return job;
        if (job.status() == Status.INVALID && job.rowCount() == 0) return job;
        validationLockProbe.afterTaskLock(id);
        List<Error> errors = new ArrayList<>();
        List<StagingRow> stagedRows = repository.rows(id);
        List<Prepared> prepared = prepare(job, stagedRows, errors);
        if (prepared.size() > MAX_ROOTS) {
            errors.add(new Error(0, null, "ROOT_LIMIT_EXCEEDED", "单个任务最多确认 100 个根聚合。"));
        }
        List<Object> preparedCommands = prepared.stream().map(Prepared::command).toList();
        if (BatchMutationLimits.exceedsEditableCellLimit(editableCellCount(preparedCommands))) {
            errors.add(new Error(0, null, "BATCH_MUTATION_LIMIT_EXCEEDED", "单个任务最多确认 5,000 个可编辑单元格。"));
        }
        rejectDuplicateContractNumbers(job.module(), prepared, errors);
        for (Prepared row : prepared) {
            try {
                preflight(job, row.command(), principal, row.rowNumber());
            } catch (RuntimeException failure) {
                // 领域预检的失败会被折叠成行错误；不落日志的话，DOMAIN_REJECTED 这类兜底码无法定位根因。
                LOGGER.warn("Import preflight rejected row {} with {}: {}",
                        row.rowNumber(), errorCode(failure), failure.toString(), failure);
                errors.add(new Error(row.rowNumber(), null, errorCode(failure), "未通过现有年度、字典、合同、范围或编辑授权校验。"));
            }
        }
        repository.replaceErrors(id, errors);
        Status status = errors.isEmpty() ? Status.VALIDATED : Status.INVALID;
        repository.updateCounts(id, status, stagedRows.size(), errors.isEmpty() ? prepared.size() : 0, errors.size(),
                errors.isEmpty() ? null : errors.getFirst().code());
        return requireOwned(id, principal).job();
    }

    public Job get(UUID id) {
        return requireOwned(id, guard.requireAuthenticated()).job();
    }

    public Preview preview(UUID id) {
        ImportJobRepository.StoredJob job = requireOwned(id, guard.requireAuthenticated());
        List<Map<String, String>> rows = repository.rows(id).stream().limit(50).map(StagingRow::values).toList();
        return new Preview(job.job().rowCount(), job.job().validRowCount(), job.job().errorCount(), rows, job.job().errors());
    }

    /** Confirms each bounded domain batch in one outer transaction, so any later failure rolls all writes back. */
    @Transactional
    public Job confirm(UUID id, String confirmationKey) {
        IamPrincipal principal = guard.requireAuthenticated();
        ImportJobRepository.StoredJob stored = requireOwnedForConfirmation(id, principal);
        Job job = stored.job();
        String confirmationHash = AuditDigest.sha256(job.fileSha256() + '|' + job.module() + '|' + job.year());
        IdempotencyKey key;
        try {
            key = new IdempotencyKey(confirmationKey);
        } catch (RuntimeException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONFIRMATION_KEY_INVALID");
        }
        if (job.status() == Status.CONFIRMED) {
            if (!key.value().equals(stored.confirmationKey()) || !confirmationHash.equalsIgnoreCase(stored.confirmationHash())) {
                throw new BusinessException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED");
            }
            return job;
        }
        if (job.status() != Status.VALIDATED) throw new BusinessException(HttpStatus.CONFLICT, "IMPORT_NOT_VALIDATED");
        List<Object> commands = confirmedCommands(job, repository.rows(id));
        Actor actor = new Actor(principal.userId().toString());
        for (int start = 0; start < commands.size(); start += MAX_ROOTS) {
            List<Object> batch = commands.subList(start, Math.min(start + MAX_ROOTS, commands.size()));
            String hash = AuditDigest.sha256(confirmationHash + '|' + start);
            if (job.module() == ImportTemplate.Module.BUDGET) {
                if (structured(job.templateVersion())) {
                    budgetDetails.batchSave(new BudgetDetailBatchSaveCommand(job.year(),
                            batch.stream().map(BudgetDetailProjectCommand.class::cast).toList(),
                            new IdempotencyKey("import-" + id + '-' + start), new RequestHash(hash), editableCellCount(batch)), actor);
                } else {
                    budgets.batchSave(new BudgetBatchSaveCommand(job.year(), batch.stream().map(BudgetProjectCommand.class::cast).toList(),
                            new IdempotencyKey("import-" + id + '-' + start), new RequestHash(hash), editableCellCount(batch)), actor);
                }
            } else {
                contracts.batchSave(new ContractBatchSaveCommand(job.year(), batch.stream().map(ContractUpsertCommand.class::cast).toList(),
                        new IdempotencyKey("import-" + id + '-' + start), new RequestHash(hash), editableCellCount(batch),
                        structured(job.templateVersion())), actor);
            }
        }
        repository.markConfirmed(id, key.value(), confirmationHash);
        return requireOwned(id, principal).job();
    }

    private void preflight(Job job, Object command, IamPrincipal principal, int row) {
        preflightTransactions.executeWithoutResult(status -> {
            Actor actor = new Actor(principal.userId().toString());
            String hash = AuditDigest.sha256(job.fileSha256() + "|preflight|" + row);
            if (job.module() == ImportTemplate.Module.BUDGET) {
                if (command instanceof BudgetDetailProjectCommand detailProject) {
                    budgetDetails.batchSave(new BudgetDetailBatchSaveCommand(job.year(), List.of(detailProject),
                            new IdempotencyKey("preflight-" + job.id() + '-' + row), new RequestHash(hash), editableCellCount(command)), actor);
                } else {
                    budgets.batchSave(new BudgetBatchSaveCommand(job.year(), List.of((BudgetProjectCommand) command),
                            new IdempotencyKey("preflight-" + job.id() + '-' + row), new RequestHash(hash), editableCellCount(command)), actor);
                }
            } else {
                contracts.batchSave(new ContractBatchSaveCommand(job.year(), List.of((ContractUpsertCommand) command),
                        new IdempotencyKey("preflight-" + job.id() + '-' + row), new RequestHash(hash), editableCellCount(command),
                        structured(job.templateVersion())), actor);
            }
            status.setRollbackOnly();
        });
    }

    /** V3 与 V4 都走「明细行代表子记录」的领域写入路径。 */
    private static boolean structured(String templateVersion) {
        return "3".equals(templateVersion) || "4".equals(templateVersion);
    }

    private List<Prepared> prepare(Job job, List<StagingRow> rows, List<Error> errors) {
        boolean clause = structured(job.templateVersion());
        Context context = new Context(job.year(), "4".equals(job.templateVersion()), new Labels(), new ContractRefs());
        if (job.module() == ImportTemplate.Module.CONTRACT) {
            return clause ? prepareClauseContracts(rows, errors, context) : prepareContracts(rows, errors);
        }
        return clause ? prepareDetailBudgets(rows, errors, context) : prepareBudgets(rows, errors);
    }

    private List<Prepared> prepareContracts(List<StagingRow> rows, List<Error> errors) {
        List<Prepared> prepared = new ArrayList<>();
        for (StagingRow row : rows) {
            try {
                prepared.add(new Prepared(row.rowNumber(), contract(row.values())));
            } catch (FieldFailure failure) {
                errors.add(new Error(row.rowNumber(), failure.column(), failure.code(), "字段值不符合导入规则。"));
            } catch (RuntimeException failure) {
                errors.add(new Error(row.rowNumber(), null, "ROW_INVALID", "行数据无法转换为受控业务命令。"));
            }
        }
        return prepared;
    }

    /** A V3 contract worksheet represents one aggregate across zero or more payment-clause rows. */
    private List<Prepared> prepareClauseContracts(List<StagingRow> rows, List<Error> errors, Context context) {
        Map<String, List<StagingRow>> aggregates = new LinkedHashMap<>();
        for (StagingRow row : rows) {
            try {
                SourceReference source = source(row.values(), "sourceId", "sourceVersion");
                String key = source.id() == null
                        ? "number:" + ContractNumber.normalize(required(row.values(), "contractNumber"))
                        : "id:" + source.id();
                aggregates.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
            } catch (FieldFailure failure) {
                errors.add(new Error(row.rowNumber(), failure.column(), failure.code(), "字段值不符合导入规则。"));
            } catch (RuntimeException failure) {
                errors.add(new Error(row.rowNumber(), null, "ROW_INVALID", "行数据无法转换为受控业务命令。"));
            }
        }
        List<Prepared> prepared = new ArrayList<>();
        for (List<StagingRow> aggregateRows : aggregates.values()) {
            StagingRow first = aggregateRows.getFirst();
            try {
                prepared.add(new Prepared(first.rowNumber(), clauseContract(aggregateRows, context)));
            } catch (FieldFailure failure) {
                errors.add(new Error(first.rowNumber(), failure.column(), failure.code(),
                        "同一合同编号的多行必须使用相同的合同名称等合同级字段；"
                                + "如要创建多份合同，请为每份合同填写不同的合同编号（同一合同的第 2 行起编号留空即沿用上一行）。"));
            } catch (RuntimeException failure) {
                errors.add(new Error(first.rowNumber(), null, "ROW_INVALID", "合同条款行无法转换为受控业务命令。"));
            }
        }
        return prepared;
    }

    /** A budget worksheet represents one aggregate across one or more monthly-detail rows. */
    private List<Prepared> prepareBudgets(List<StagingRow> rows, List<Error> errors) {
        List<Prepared> prepared = new ArrayList<>();
        Map<UUID, List<StagingRow>> updates = new LinkedHashMap<>();
        for (StagingRow row : rows) {
            try {
                SourceReference source = source(row.values(), "sourceId", "sourceVersion");
                if (source.id() == null) {
                    prepared.add(new Prepared(row.rowNumber(), budget(List.of(row))));
                } else {
                    updates.computeIfAbsent(source.id(), ignored -> new ArrayList<>()).add(row);
                }
            } catch (FieldFailure failure) {
                errors.add(new Error(row.rowNumber(), failure.column(), failure.code(), "字段值不符合导入规则。"));
            } catch (RuntimeException failure) {
                errors.add(new Error(row.rowNumber(), null, "ROW_INVALID", "行数据无法转换为受控业务命令。"));
            }
        }
        for (List<StagingRow> aggregateRows : updates.values()) {
            StagingRow first = aggregateRows.getFirst();
            try {
                prepared.add(new Prepared(first.rowNumber(), budget(aggregateRows)));
            } catch (FieldFailure failure) {
                errors.add(new Error(first.rowNumber(), failure.column(), failure.code(), "同一预算项目的多行值不一致或字段非法。"));
            } catch (RuntimeException failure) {
                errors.add(new Error(first.rowNumber(), null, "ROW_INVALID", "预算项目行无法转换为受控业务命令。"));
            }
        }
        return prepared;
    }

    private List<Object> confirmedCommands(Job job, List<StagingRow> rows) {
        List<Error> errors = new ArrayList<>();
        List<Prepared> prepared = prepare(job, rows, errors);
        rejectDuplicateContractNumbers(job.module(), prepared, errors);
        if (prepared.size() > MAX_ROOTS || !errors.isEmpty()) {
            throw new BusinessException(HttpStatus.CONFLICT, "IMPORT_REQUIRES_REVALIDATION");
        }
        return prepared.stream().map(Prepared::command).toList();
    }

    private BudgetProjectCommand budget(List<StagingRow> rows) {
        Map<String, String> root = rows.getFirst().values();
        assertBudgetRootConsistency(rows, root);
        SourceReference source = source(root, "sourceId", "sourceVersion");
        List<BudgetMonthlyDetailCommand> details = new ArrayList<>();
        for (StagingRow row : rows) {
            BudgetMonthlyDetailCommand detail = monthlyDetail(row.values());
            if (detail != null) details.add(detail);
        }
        return new BudgetProjectCommand(source.id(), source.version(), required(root, "projectName"), required(root, "primaryCategoryCode"),
                blank(root, "secondaryCategoryCode"), date(root, "projectStartDate"), date(root, "expectedAcceptanceDate"),
                requiredMoney(root, "annualExpectedExpenditure", MoneyUnit.WAN), money(root, "quarterOneTotal", MoneyUnit.WAN),
                money(root, "quarterTwoTotal", MoneyUnit.WAN), money(root, "quarterThreeTotal", MoneyUnit.WAN),
                money(root, "quarterFourTotal", MoneyUnit.WAN), money(root, "total", MoneyUnit.WAN), money(root, "lastYearAccrual", MoneyUnit.WAN),
                money(root, "currentYearAccrual", MoneyUnit.WAN), money(root, "currentYearBudget", MoneyUnit.WAN),
                money(root, "writeOffAmount", MoneyUnit.WAN), bool(root, "active"), uuid(root, "departmentId"),
                uuid(root, "businessGroupId"), uuid(root, "ownerId"), details);
    }

    /** A V3 worksheet represents one project aggregate across month-free contract-detail rows. */
    private List<Prepared> prepareDetailBudgets(List<StagingRow> rows, List<Error> errors, Context context) {
        List<Prepared> prepared = new ArrayList<>();
        Map<String, List<StagingRow>> aggregates = new LinkedHashMap<>();
        for (StagingRow row : rows) {
            try {
                SourceReference source = source(row.values(), "sourceId", "sourceVersion");
                String key;
                if (source.id() != null) key = "id:" + source.id();
                else if (context.labelMode()) {
                    // 中文模板只支持新增：同项目名称与分类的连续行归为一个项目，可带多条合同明细。
                    key = "name:" + blank(row.values(), "projectName") + '|' + blank(row.values(), "primaryCategoryCode")
                            + '|' + blank(row.values(), "secondaryCategoryCode");
                } else key = "row:" + row.rowNumber();
                aggregates.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
            } catch (FieldFailure failure) {
                errors.add(new Error(row.rowNumber(), failure.column(), failure.code(), "字段值不符合预算 V3 导入规则。"));
            } catch (RuntimeException failure) {
                errors.add(new Error(row.rowNumber(), null, "ROW_INVALID", "预算 V3 行无法转换为受控业务命令。"));
            }
        }
        for (List<StagingRow> aggregateRows : aggregates.values()) {
            StagingRow first = aggregateRows.getFirst();
            try {
                prepared.add(new Prepared(first.rowNumber(), detailBudget(aggregateRows, context)));
            } catch (FieldFailure failure) {
                errors.add(new Error(first.rowNumber(), failure.column(), failure.code(), "同一预算项目的 V3 多行值不一致或字段非法。"));
            } catch (RuntimeException failure) {
                errors.add(new Error(first.rowNumber(), null, "ROW_INVALID", "预算 V3 项目行无法转换为受控业务命令。"));
            }
        }
        return prepared;
    }

    private BudgetDetailProjectCommand detailBudget(List<StagingRow> rows, Context context) {
        Map<String, String> root = rows.getFirst().values();
        assertDetailBudgetRootConsistency(rows, root);
        SourceReference source = source(root, "sourceId", "sourceVersion");
        List<BudgetContractDetailCommand> details = new ArrayList<>();
        for (StagingRow row : rows) {
            BudgetContractDetailCommand detail = contractDetail(row.values(), context);
            if (detail != null) details.add(detail);
        }
        BudgetModelVersion modelVersion;
        try {
            modelVersion = BudgetModelVersion.valueOf(required(root, "modelVersion"));
        } catch (IllegalArgumentException exception) {
            throw new FieldFailure("modelVersion", "BUDGET_MODEL_VERSION_INVALID");
        }
        return new BudgetDetailProjectCommand(source.id(), source.version(), modelVersion,
                required(root, "projectName"), dictionary(root, "primaryCategoryCode", "BUDGET_CATEGORY", context),
                dictionary(root, "secondaryCategoryCode", "BUDGET_CATEGORY", context),
                dictionary(root, "itCategoryCode", "BUDGET_IT_CATEGORY", context),
                dictionary(root, "stockStatusCode", "BUDGET_STOCK_STATUS", context),
                money(root, "previousYearExecuted", MoneyUnit.YUAN),
                money(root, "projectAmount", MoneyUnit.YUAN), money(root, "approvalAmount", MoneyUnit.YUAN),
                money(root, "quarterOneTotal", MoneyUnit.YUAN), money(root, "quarterTwoTotal", MoneyUnit.YUAN),
                money(root, "quarterThreeTotal", MoneyUnit.YUAN), money(root, "quarterFourTotal", MoneyUnit.YUAN),
                blank(root, "budgetAmountDescription"), money(root, "fixedAssetBudgetExcludingTax", MoneyUnit.YUAN),
                blank(root, "fixedAssetBudgetDescription"), money(root, "fixedAssetExecuted", MoneyUnit.YUAN),
                blank(root, "remarks"), bool(root, "active"), uuid(root, "departmentId"), uuid(root, "businessGroupId"),
                blank(root, "businessGroupName"), uuid(root, "ownerId"), blank(root, "ownerName"),
                blank(root, "projectContent"), blank(root, "techInvestmentType"), details);
    }

    private static void assertDetailBudgetRootConsistency(List<StagingRow> rows, Map<String, String> root) {
        List<String> columns = List.of("modelVersion", "projectName", "primaryCategoryCode", "secondaryCategoryCode",
                "itCategoryCode", "stockStatusCode", "projectStartDate", "expectedAcceptanceDate", "previousYearExecuted",
                "projectAmount", "approvalAmount", "quarterOneTotal", "quarterTwoTotal", "quarterThreeTotal", "quarterFourTotal",
                "budgetAmountDescription", "fixedAssetBudgetExcludingTax", "fixedAssetBudgetDescription", "fixedAssetExecuted",
                "remarks", "active", "departmentId", "businessGroupId", "businessGroupName", "ownerId", "ownerName",
                "sourceId", "sourceVersion");
        for (StagingRow row : rows) {
            for (String column : columns) {
                if (!java.util.Objects.equals(blank(root, column), blank(row.values(), column))) {
                    throw new FieldFailure(column, "BUDGET_PROJECT_ROW_CONFLICT");
                }
            }
        }
    }

    private BudgetContractDetailCommand contractDetail(Map<String, String> row, Context context) {
        SourceReference source = source(row, "contractDetailSourceId", "contractDetailSourceVersion");
        // 中文模板只有合同编号：按导入年度解析出合同 id，V3 仍使用模板里的 contractId 列。
        String contractNumber = blank(row, "contractNumber");
        UUID contractId = context.labelMode()
                ? (contractNumber == null ? null : context.contractRefs().id(context.year(), contractNumber))
                : uuid(row, "contractId");
        if (contractId == null) {
            if (source.id() != null || hasAny(row, "contractFiscalYear", "paymentStatusCode", "paymentDate", "paymentAmount",
                    "writeOffAmount", "writeOffDate", "executionRemarks", "contractDetailActive", "contractNumber")) {
                throw new FieldFailure(context.labelMode() ? "contractNumber" : "contractId",
                        context.labelMode() && contractNumber != null ? "CONTRACT_NOT_FOUND" : "BUDGET_CONTRACT_DETAIL_REFERENCE_ORPHANED");
            }
            return null;
        }
        int contractFiscalYear = context.labelMode() ? context.year() : requiredInt(row, "contractFiscalYear");
        return new BudgetContractDetailCommand(source.id(), source.version(), contractFiscalYear,
                contractId, dictionary(row, "paymentStatusCode", "BUDGET_PAYMENT_STATUS", context), date(row, "paymentDate"),
                money(row, "paymentAmount", MoneyUnit.YUAN), money(row, "taxAmount", MoneyUnit.YUAN),
                money(row, "writeOffAmount", MoneyUnit.YUAN),
                date(row, "writeOffDate"), blank(row, "executionRemarks"), bool(row, "contractDetailActive"));
    }

    /**
     * 读取字典列。中文模板（V4）只接受页面显示的中文标签，填代码会在这一行报错；
     * 旧的英文表头模板继续按代码走，行为不变。
     */
    private String dictionary(Map<String, String> row, String column, String type, Context context) {
        String value = blank(row, column);
        if (value == null || !context.labelMode()) return value;
        String code = context.labels().code(type, value);
        if (code == null) throw new FieldFailure(column, "DICTIONARY_LABEL_UNKNOWN");
        return code;
    }

    private static void assertBudgetRootConsistency(List<StagingRow> rows, Map<String, String> root) {
        List<String> rootColumns = List.of("projectName", "primaryCategoryCode", "secondaryCategoryCode", "projectStartDate",
                "expectedAcceptanceDate", "annualExpectedExpenditure", "quarterOneTotal", "quarterTwoTotal", "quarterThreeTotal",
                "quarterFourTotal", "total", "lastYearAccrual", "currentYearAccrual", "currentYearBudget", "writeOffAmount",
                "active", "departmentId", "businessGroupId", "ownerId", "sourceId", "sourceVersion");
        for (StagingRow row : rows) {
            for (String column : rootColumns) {
                if (!java.util.Objects.equals(blank(root, column), blank(row.values(), column))) {
                    throw new FieldFailure(column, "BUDGET_PROJECT_ROW_CONFLICT");
                }
            }
        }
    }

    private BudgetMonthlyDetailCommand monthlyDetail(Map<String, String> row) {
        SourceReference source = source(row, "monthlyDetailSourceId", "monthlyDetailSourceVersion");
        if (blank(row, "contractId") == null) {
            if (source.id() != null) throw new FieldFailure("contractId", "MONTHLY_DETAIL_REFERENCE_ORPHANED");
            return null;
        }
        UUID contractId = uuid(row, "contractId");
        if (contractId == null) throw new FieldFailure("contractId", "REQUIRED");
        return new BudgetMonthlyDetailCommand(source.id(), source.version(), required(row, "monthCode"), contractId,
                money(row, "plannedAmount", MoneyUnit.WAN), bool(row, "monthlyDetailActive"));
    }

    private ContractUpsertCommand contract(Map<String, String> row) {
        SourceReference source = source(row, "sourceId", "sourceVersion");
        return new ContractUpsertCommand(source.id(), source.version(), required(row, "contractNumber"), required(row, "name"), bool(row, "active"),
                blank(row, "counterparty"), date(row, "signedDate"), date(row, "effectiveStartDate"), date(row, "expirationDate"),
                money(row, "totalAmount", MoneyUnit.YUAN), money(row, "payableAmount", MoneyUnit.YUAN), blank(row, "archiveStatusCode"),
                blank(row, "contractStatusCode"), blank(row, "autoRenewCode"), blank(row, "exposureCode"), blank(row, "accrualStatusCode"),
                money(row, "lastYearAccrual", MoneyUnit.YUAN), money(row, "currentYearAccrual", MoneyUnit.YUAN),
                money(row, "currentYearBudget", MoneyUnit.YUAN), money(row, "writeOffAmount", MoneyUnit.YUAN),
                // V2/V3 工作簿模板暂无领域分类/信息科技投入列，导入时置空，可在页面补填。
                null, null, uuid(row, "departmentId"), uuid(row, "businessGroupId"), uuid(row, "ownerId"), List.of());
    }

    private ContractUpsertCommand clauseContract(List<StagingRow> rows, Context context) {
        Map<String, String> root = rows.getFirst().values();
        assertContractV3RootConsistency(rows, root);
        SourceReference source = source(root, "sourceId", "sourceVersion");
        List<ContractExecutionLineCommand> lines = new ArrayList<>();
        for (StagingRow row : rows) {
            ContractExecutionLineCommand line = clauseLine(row.values(), context);
            if (line != null) lines.add(line);
        }
        ContractMainDetails details = new ContractMainDetails(
                blank(root, "vendorGroupName"), blank(root, "projectOwnerName"), blank(root, "handlerName"),
                blank(root, "signatoryName"), integer(root, "originalCopyCount"), money(root, "exposureAmount", MoneyUnit.YUAN),
                money(root, "executedExposureAmount", MoneyUnit.YUAN), uuid(root, "requestDepartmentId"),
                uuid(root, "costDepartmentId"), blank(root, "remarks"));
        return new ContractUpsertCommand(source.id(), source.version(), required(root, "contractNumber"), required(root, "name"),
                bool(root, "active"), blank(root, "counterparty"), date(root, "signedDate"), date(root, "effectiveStartDate"),
                date(root, "expirationDate"), money(root, "totalAmount", MoneyUnit.YUAN), null,
                dictionary(root, "archiveStatusCode", "CONTRACT_ARCHIVE_STATUS", context),
                dictionary(root, "contractStatusCode", "CONTRACT_STATUS", context),
                dictionary(root, "autoRenewCode", "CONTRACT_AUTO_RENEW", context),
                dictionary(root, "exposureCode", "CONTRACT_EXPOSURE", context),
                null, null, null, null, null,
                blank(root, "itDomainCategory"), blank(root, "techInvestmentType"),
                uuid(root, "departmentId"), uuid(root, "businessGroupId"),
                uuid(root, "ownerId"), lines, details);
    }

    private static void assertContractV3RootConsistency(List<StagingRow> rows, Map<String, String> root) {
        List<String> rootColumns = List.of(
                "contractNumber", "name", "active", "counterparty", "signedDate", "effectiveStartDate", "expirationDate",
                "totalAmount", "archiveStatusCode", "contractStatusCode", "autoRenewCode", "exposureCode",
                "procurementMajorCode", "procurementMinorCode", "procurementFiveCode", "tb1Code", "tb2Code", "tb3Code",
                "departmentId", "businessGroupId", "ownerId", "vendorGroupName", "projectOwnerName", "handlerName",
                "signatoryName", "originalCopyCount", "exposureAmount", "executedExposureAmount", "requestDepartmentId",
                "costDepartmentId", "remarks", "sourceId", "sourceVersion");
        for (StagingRow row : rows) {
            for (String column : rootColumns) {
                if (!java.util.Objects.equals(blank(root, column), blank(row.values(), column))) {
                    throw new FieldFailure(column, "CONTRACT_ROOT_ROW_CONFLICT");
                }
            }
        }
    }

    private ContractExecutionLineCommand clauseLine(Map<String, String> row, Context context) {
        String[] clauseColumns = {
                "executionLineSortOrder", "clauseText", "clausePayableAmount", "clauseAccrualStatus", "clauseAccrualDate",
                "clauseAccrualAmount", "clauseAccrualTaxAmount", "clausePaymentStatus", "clausePaymentDate",
                "taxIncludedAmount", "taxExcludedAmount", "taxAmount",
                "executionLineActive", "executionLineSourceId", "executionLineSourceVersion"
        };
        if (!hasAny(row, clauseColumns)) return null;
        SourceReference source = source(row, "executionLineSourceId", "executionLineSourceVersion");
        ContractClauseTerms clause = new ContractClauseTerms(blank(row, "clauseText"),
                money(row, "clausePayableAmount", MoneyUnit.YUAN),
                enumLabel(row, "clauseAccrualStatus", BusinessImportLayout.ACCRUAL_STATUS_LABELS, context.labelMode(),
                        ContractClauseTerms.AccrualStatus.class),
                date(row, "clauseAccrualDate"), money(row, "clauseAccrualAmount", MoneyUnit.YUAN),
                enumLabel(row, "clausePaymentStatus", BusinessImportLayout.CLAUSE_PAYMENT_STATUS_LABELS, context.labelMode(),
                        ContractClauseTerms.ClausePaymentStatus.class),
                date(row, "clausePaymentDate"),
                // 计提税额在旧模板里没有列，读出来恒为 null；新模板按「含税 − 税额」由服务端重算。
                money(row, "clauseAccrualTaxAmount", MoneyUnit.YUAN), null);
        return new ContractExecutionLineCommand(source.id(), source.version(), requiredInt(row, "executionLineSortOrder"),
                null, null, null, null, money(row, "taxIncludedAmount", MoneyUnit.YUAN),
                money(row, "taxExcludedAmount", MoneyUnit.YUAN), money(row, "taxAmount", MoneyUnit.YUAN),
                null, bool(row, "executionLineActive"), clause);
    }

    /** 中文模板把枚举列写成页面文案，先翻译再取值；旧模板已是枚举名，行为不变。 */
    private static <T extends Enum<T>> T enumLabel(Map<String, String> row, String column, Map<String, String> labels,
            boolean labelMode, Class<T> type) {
        String value = blank(row, column);
        if (value == null) return null;
        if (labelMode) {
            String code = labels.get(value);
            if (code == null) throw new FieldFailure(column, "ENUM_LABEL_UNKNOWN");
            value = code;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            throw new FieldFailure(column, "ENUM_INVALID");
        }
    }

    private static SourceReference source(Map<String, String> row, String idColumn, String versionColumn) {
        String sourceId = blank(row, idColumn);
        String sourceVersion = blank(row, versionColumn);
        if ((sourceId == null) != (sourceVersion == null)) {
            throw new FieldFailure(sourceId == null ? idColumn : versionColumn, "SOURCE_REFERENCE_INCOMPLETE");
        }
        if (sourceId == null) return new SourceReference(null, null);
        UUID id;
        try {
            id = UUID.fromString(sourceId);
        } catch (IllegalArgumentException exception) {
            throw new FieldFailure(idColumn, "SOURCE_ID_INVALID");
        }
        try {
            long version = Long.parseLong(sourceVersion);
            if (version < 0) throw new NumberFormatException("negative version");
            return new SourceReference(id, version);
        } catch (NumberFormatException exception) {
            throw new FieldFailure(versionColumn, "SOURCE_VERSION_INVALID");
        }
    }

    private void rejectDuplicateContractNumbers(ImportTemplate.Module module, List<Prepared> prepared, List<Error> errors) {
        if (module != ImportTemplate.Module.CONTRACT) return;
        Map<String, Integer> seen = new HashMap<>();
        for (Prepared row : prepared) {
            String number = ContractNumber.normalize(((ContractUpsertCommand) row.command()).contractNumber());
            Integer first = seen.putIfAbsent(number, row.rowNumber());
            if (first != null) errors.add(new Error(row.rowNumber(), "contractNumber", "DUPLICATE_CONTRACT_IN_BATCH", "合同编号在导入文件中重复。"));
        }
    }

    private ImportJobRepository.StoredJob requireOwned(UUID id, IamPrincipal principal) {
        return requireOwned(repository.get(id), principal);
    }

    private ImportJobRepository.StoredJob requireOwnedForConfirmation(UUID id, IamPrincipal principal) {
        return requireOwned(repository.getForConfirmation(id), principal);
    }

    private static ImportJobRepository.StoredJob requireOwned(ImportJobRepository.StoredJob stored, IamPrincipal principal) {
        if (stored == null) throw new BusinessException(HttpStatus.NOT_FOUND, "IMPORT_JOB_NOT_FOUND");
        if (!stored.requestedBy().equals(principal.userId().value())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "IMPORT_JOB_FORBIDDEN");
        }
        return stored;
    }

    private static Map<String, String> toMap(ImportTemplate template, List<String> values) {
        if (values.size() > template.columns().size()) throw new ImportRejectedException("COLUMN_LIMIT_EXCEEDED");
        Map<String, String> row = new HashMap<>();
        for (int index = 0; index < template.columns().size(); index++) {
            row.put(template.columns().get(index), index < values.size() ? SpreadsheetText.restore(values.get(index)) : "");
        }
        return Map.copyOf(row);
    }

    private static String required(Map<String, String> row, String column) {
        String value = blank(row, column);
        if (value == null) throw new FieldFailure(column, "REQUIRED");
        return value;
    }

    private static String blank(Map<String, String> row, String column) {
        String value = row.get(column);
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static UUID uuid(Map<String, String> row, String column) {
        String value = blank(row, column);
        if (value == null) return null;
        try { return UUID.fromString(value); } catch (IllegalArgumentException exception) { throw new FieldFailure(column, "UUID_INVALID"); }
    }

    private static UUID requiredUuid(Map<String, String> row, String column) {
        UUID value = uuid(row, column);
        if (value == null) throw new FieldFailure(column, "REQUIRED");
        return value;
    }

    private static int requiredInt(Map<String, String> row, String column) {
        String value = required(row, column);
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new FieldFailure(column, "INTEGER_INVALID");
        }
    }

    private static Integer integer(Map<String, String> row, String column) {
        String value = blank(row, column);
        if (value == null) return null;
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException exception) {
            throw new FieldFailure(column, "INTEGER_INVALID");
        }
    }

    private static <T extends Enum<T>> T enumValue(Map<String, String> row, String column, Class<T> type) {
        String value = blank(row, column);
        if (value == null) return null;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            throw new FieldFailure(column, "ENUM_INVALID");
        }
    }

    private static boolean hasAny(Map<String, String> row, String... columns) {
        for (String column : columns) if (blank(row, column) != null) return true;
        return false;
    }

    private static Boolean bool(Map<String, String> row, String column) {
        String value = blank(row, column);
        if (value == null) return null;
        if ("true".equalsIgnoreCase(value)) return true;
        if ("false".equalsIgnoreCase(value)) return false;
        throw new FieldFailure(column, "BOOLEAN_INVALID");
    }

    private static final java.util.regex.Pattern DATE_SERIAL = java.util.regex.Pattern.compile("\\d{5}(\\.\\d+)?");
    /** Excel「1900 日期系统」的序列号起点（含其历史遗留的 1900-02-29），实测 46385 = 2026-12-29。 */
    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);

    /**
     * 日期列既接受文本 {@code yyyy-MM-dd}，也接受表格里的日期型单元格——后者在 XLSX 中存的是序列号
     * （显示成 2026-12-29，底层是 46389），只按文本解析会让正常填写的文件报 DATE_INVALID。
     * 五位数区间限定在 1973-2042，避免把普通整数误读成日期。
     */
    private static LocalDate date(Map<String, String> row, String column) {
        String value = blank(row, column);
        if (value == null) return null;
        if (DATE_SERIAL.matcher(value).matches()) {
            long serial = (long) Double.parseDouble(value);
            if (serial < 20000 || serial > 60000) throw new FieldFailure(column, "DATE_INVALID");
            return EXCEL_EPOCH.plusDays(serial);
        }
        try { return LocalDate.parse(value); } catch (RuntimeException exception) { throw new FieldFailure(column, "DATE_INVALID"); }
    }

    private static MoneyCents requiredMoney(Map<String, String> row, String column, MoneyUnit unit) {
        if (blank(row, column) == null) throw new FieldFailure(column, "REQUIRED");
        return money(row, column, unit);
    }

    private static MoneyCents money(Map<String, String> row, String column, MoneyUnit unit) {
        String value = blank(row, column);
        if (value == null) return null;
        try { return MoneyCents.parse(value, unit); } catch (RuntimeException exception) { throw new FieldFailure(column, "MONEY_PRECISION_OR_FORMAT_INVALID"); }
    }

    /** Counts the editable properties materialized by this importer, excluding source ID/version protocol fields. */
    static long editableCellCount(Object command) {
        if (command instanceof BudgetProjectCommand budget) {
            return 19L + 4L * budget.monthlyDetails().size();
        }
        if (command instanceof BudgetDetailProjectCommand budget) {
            return 26L + 10L * budget.contractDetails().size();
        }
        if (command instanceof ContractUpsertCommand contract) {
            // Frozen V2 has 27 editable root columns. V3 deliberately omits six legacy financial
            // root columns and adds ten main-detail columns, for 31 editable root cells in total.
            long rootCells = contract.details() == null ? 27L : 31L;
            return rootCells + 11L * contract.executionLines().size();
        }
        throw new IllegalArgumentException("Unsupported import command");
    }

    private static long editableCellCount(List<Object> commands) {
        return commands.stream().mapToLong(ImportService::editableCellCount).sum();
    }

    private static String permission(ImportTemplate.Module module, boolean edit) {
        return module == ImportTemplate.Module.BUDGET ? (edit ? BudgetApplicationService.BUDGET_EDIT : BudgetApplicationService.BUDGET_VIEW)
                : (edit ? ContractApplicationService.CONTRACT_EDIT : ContractApplicationService.CONTRACT_VIEW);
    }

    private static String canonical(Map<String, String> row) {
        return row.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(entry -> entry.getKey() + '=' + entry.getValue())
                .reduce((left, right) -> left + '\n' + right).orElse("");
    }

    private static String sha256(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception exception) { throw new IllegalStateException("SHA-256 unavailable", exception); }
    }

    private static String errorCode(RuntimeException error) {
        return error instanceof BusinessException business ? business.code() : "DOMAIN_REJECTED";
    }

    private record SourceReference(UUID id, Long version) { }
    private record Prepared(int rowNumber, Object command) { }
    private static final class FieldFailure extends RuntimeException {
        private final String column;
        private final String code;
        private FieldFailure(String column, String code) { this.column = column; this.code = code; }
        private String column() { return column; }
        private String code() { return code; }
    }
}

package com.smartbusiness.platform.importexport;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

import com.smartbusiness.platform.budget.application.BudgetApplicationService;
import com.smartbusiness.platform.budget.application.BudgetContractDetailItem;
import com.smartbusiness.platform.budget.application.BudgetMonthlyDetailItem;
import com.smartbusiness.platform.budget.application.BudgetModelVersion;
import com.smartbusiness.platform.budget.application.BudgetProjectItem;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.contract.application.ContractApplicationService;
import com.smartbusiness.platform.contract.application.ContractSheetItem;
import com.smartbusiness.platform.contract.application.ContractSheetQuery;
import com.smartbusiness.platform.contract.domain.ContractClauseTerms;
import com.smartbusiness.platform.contract.domain.ContractExecutionLine;
import com.smartbusiness.platform.contract.domain.ContractMainDetails;
import com.smartbusiness.platform.dictionary.DictionaryResolver;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Produces bounded workbooks from permission and DataScope-aware application queries. */
@Service
public final class ExportService {
    static final int MAX_EXPORT_ROWS = XlsxCodec.MAX_ROWS - 3;
    private static final long MAX_EXPORT_NANOS = Duration.ofMinutes(2).toNanos();
    private static final Semaphore EXPORT_SLOTS = new Semaphore(2, true);

    private final BudgetApplicationService budgets;
    private final ContractApplicationService contracts;
    private final DictionaryResolver dictionaries;
    private final XlsxCodec codec = new XlsxCodec();

    public ExportService(BudgetApplicationService budgets, ContractApplicationService contracts, DictionaryResolver dictionaries) {
        this.budgets = budgets;
        this.contracts = contracts;
        this.dictionaries = dictionaries;
    }

    /** Creates a bounded temporary workbook that is copied to HTTP without retaining it on the heap. */
    public ExportFile template(ImportTemplate.Module module, Integer version) {
        return generate(resolveTemplate(module, version), sink -> { });
    }

    /** Writes every page immediately and releases the page before fetching the next one. */
    public ExportFile exportBudget(int year, Integer version) {
        ImportTemplate template = resolveTemplate(ImportTemplate.Module.BUDGET, version);
        return generate(template, sink -> {
            String cursor = null;
            do {
                var page = budgets.query(year, 100, cursor);
                for (BudgetProjectItem project : page.items()) {
                    if ("2".equals(template.version())) writeBudgetV2(project, sink);
                    else writeBudgetV3(project, sink);
                }
                cursor = page.page().nextCursor();
            } while (cursor != null);
        });
    }

    private void writeBudgetV2(BudgetProjectItem project, XlsxCodec.RowSink sink) throws IOException {
        if (project.modelVersion() != BudgetModelVersion.LEGACY) return;
        List<BudgetMonthlyDetailItem> activeDetails = project.monthlyDetails().stream()
                .filter(BudgetMonthlyDetailItem::active).toList();
        if (activeDetails.isEmpty()) sink.write(budgetV2Row(project, null));
        else for (BudgetMonthlyDetailItem detail : activeDetails) sink.write(budgetV2Row(project, detail));
    }

    private void writeBudgetV3(BudgetProjectItem project, XlsxCodec.RowSink sink) throws IOException {
        if (project.modelVersion() != BudgetModelVersion.DETAIL) return;
        List<BudgetContractDetailItem> activeDetails = project.contractDetails().stream()
                .filter(BudgetContractDetailItem::active).toList();
        if (activeDetails.isEmpty()) sink.write(budgetV3Row(project, null));
        else for (BudgetContractDetailItem detail : activeDetails) sink.write(budgetV3Row(project, detail));
    }

    /** Writes every page immediately and releases the page before fetching the next one. */
    public ExportFile exportContracts(int year) {
        return exportContracts(year, null);
    }

    /** Writes the selected historical or current contract wire format without changing V2 semantics. */
    public ExportFile exportContracts(int year, Integer version) {
        ImportTemplate template = resolveTemplate(ImportTemplate.Module.CONTRACT, version);
        return generate(template, sink -> {
            String cursor = null;
            do {
                var page = contracts.query(year, new ContractSheetQuery(cursor, 100, List.of(), List.of()));
                for (ContractSheetItem contract : page.items()) {
                    if ("2".equals(template.version())) {
                        sink.write(contractV2Row(contract));
                    } else {
                        writeContractV3(contract, sink);
                    }
                }
                cursor = page.page().nextCursor();
            } while (cursor != null);
        });
    }

    private void writeContractV3(ContractSheetItem contract, XlsxCodec.RowSink sink) throws IOException {
        List<ContractExecutionLine> activeLines = contract.executionLines().stream()
                .filter(ContractExecutionLine::active).toList();
        if (activeLines.isEmpty()) sink.write(contractV3Row(contract, null));
        else for (ContractExecutionLine line : activeLines) sink.write(contractV3Row(contract, line));
    }

    public ExportFile exportBusinessBudget(int year) {
        List<String> headers = List.of(
                "预算年度", "项目一级分类", "项目二级分类", "项目/事项名称", "IT 分类", "组别", "负责人", "存量/新增",
                "项目开始时间", "预计验收时间",
                "上一年度已执行金额（元）", "项目金额（元）", "立项金额（元）", "本年度预计支出（元）",
                "一季度（元）", "二季度（元）", "三季度（元）", "四季度（元）", "年度预算金额说明",
                "固定资产预算金额（不含税，元）", "固定资产预算说明", "固定资产已执行金额（元）",
                "合同年度", "合同编号", "合同名称", "支付状态", "支付日期", "支付金额（元）",
                "纳入当年预算金额（元）", "核销金额（元）", "核销时间", "预算执行备注", "项目备注");
        return generateBusiness("年度预算表", headers, sink -> {
            String cursor = null;
            do {
                var page = budgets.query(year, 100, cursor);
                for (BudgetProjectItem project : page.items()) {
                    List<BudgetContractDetailItem> details = project.contractDetails().stream()
                            .filter(BudgetContractDetailItem::active).toList();
                    if (details.isEmpty()) sink.write(businessBudgetRow(project, null));
                    else for (BudgetContractDetailItem detail : details) sink.write(businessBudgetRow(project, detail));
                }
                cursor = page.page().nextCursor();
            } while (cursor != null);
        });
    }

    public ExportFile exportBusinessContracts(int year) {
        List<String> headers = List.of(
                "合同编号", "合同名称", "合同年度", "厂商", "最新厂商名称/集团名称/简称", "项目负责人",
                "签署日期", "合同总价款（元）", "支付条款", "应付金额（元）", "已计提状态", "计提时间",
                "计提金额（元）", "支付状态", "支付日期", "支付金额（含税，元）", "不含税价（元）", "进项税额（元）",
                "合同到期时间", "经办人", "合同签署人", "是否自动续签", "归档状态", "合同状态", "原件份数",
                "是否敞口", "敞口金额（元）", "累计执行敞口金额（元）", "请购部门", "费用归口部门", "备注",
                "大类", "小类", "“十四五”分类", "T-B-1（1）", "T-B-1（2）", "T-B-1（3）");
        return generateBusiness("合同履约表", headers, sink -> {
            String cursor = null;
            do {
                var page = contracts.query(year, new ContractSheetQuery(cursor, 100, List.of(), List.of()));
                for (ContractSheetItem contract : page.items()) {
                    List<ContractExecutionLine> lines = contract.executionLines().stream()
                            .filter(ContractExecutionLine::active).toList();
                    if (lines.isEmpty()) sink.write(businessContractRow(contract, null));
                    else for (ContractExecutionLine line : lines) sink.write(businessContractRow(contract, line));
                }
                cursor = page.page().nextCursor();
            } while (cursor != null);
        });
    }

    private ExportFile generate(ImportTemplate template, XlsxCodec.RowProducer producer) {
        return generateFile(output -> codec.write(template, bounded(producer), output));
    }

    private ExportFile generateBusiness(String sheetName, List<String> headers, XlsxCodec.RowProducer producer) {
        return generateFile(output -> codec.writeBusiness(sheetName, headers, bounded(producer), output));
    }

    private ExportFile generateFile(WorkbookWriter writer) {
        if (!EXPORT_SLOTS.tryAcquire()) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "EXPORT_CONCURRENCY_LIMIT_EXCEEDED");
        }
        Path file = null;
        boolean handedOff = false;
        try {
            file = Files.createTempFile("smart-business-export-", ".xlsx");
            Path target = file;
            try (OutputStream output = Files.newOutputStream(target)) {
                writer.write(output);
            }
            handedOff = true;
            return new ExportFile(target, EXPORT_SLOTS);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new IllegalStateException("XLSX export failed", exception);
        } finally {
            if (!handedOff) {
                if (file != null) {
                    try {
                        Files.deleteIfExists(file);
                    } catch (IOException ignored) {
                        file.toFile().deleteOnExit();
                    }
                }
                EXPORT_SLOTS.release();
            }
        }
    }

    @FunctionalInterface
    private interface WorkbookWriter {
        void write(OutputStream output) throws IOException;
    }

    static XlsxCodec.RowProducer bounded(XlsxCodec.RowProducer producer) {
        return bounded(producer, MAX_EXPORT_ROWS, System.nanoTime() + MAX_EXPORT_NANOS);
    }

    /** Package-visible overload allows the absolute row and generation limits to be verified without database fixtures. */
    static XlsxCodec.RowProducer bounded(XlsxCodec.RowProducer producer, int maxRows, long deadline) {
        int[] count = {0};
        return sink -> {
            requireDeadline(deadline);
            producer.produce(values -> {
                requireDeadline(deadline);
                if (count[0] >= maxRows) {
                    throw new BusinessException(HttpStatus.PAYLOAD_TOO_LARGE, "EXPORT_ROW_LIMIT_EXCEEDED");
                }
                sink.write(values);
                count[0]++;
            });
        };
    }

    private static void requireDeadline(long deadline) {
        if (System.nanoTime() > deadline) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "EXPORT_TIME_LIMIT_EXCEEDED");
        }
    }

    private List<String> budgetV2Row(BudgetProjectItem project, BudgetMonthlyDetailItem detail) {
        return List.of(project.projectName(), project.primaryCategoryCode(), value(project.secondaryCategoryCode()),
                value(project.projectStartDate()), value(project.expectedAcceptanceDate()), wan(project.annualExpectedExpenditureCents()),
                wan(project.quarterOneTotalCents()), wan(project.quarterTwoTotalCents()), wan(project.quarterThreeTotalCents()),
                wan(project.quarterFourTotalCents()), wan(project.totalCents()), wan(project.lastYearAccrualCents()),
                wan(project.currentYearAccrualCents()), wan(project.currentYearBudgetCents()), wan(project.writeOffAmountCents()),
                Boolean.toString(project.active()), detail == null ? "" : detail.contractId().toString(), detail == null ? "" : detail.monthCode(),
                detail == null ? "" : wan(detail.plannedAmountCents()), detail == null ? "" : detail.id().toString(),
                detail == null ? "" : Long.toString(detail.version()), detail == null ? "" : Boolean.toString(detail.active()),
                value(project.departmentId()), value(project.businessGroupId()), value(project.ownerId()), project.id().toString(), Long.toString(project.version()));
    }

    private List<String> budgetV3Row(BudgetProjectItem project, BudgetContractDetailItem detail) {
        return List.of(project.modelVersion().name(), project.projectName(), project.primaryCategoryCode(),
                value(project.secondaryCategoryCode()), value(project.itCategoryCode()), value(project.stockStatusCode()),
                value(project.projectStartDate()), value(project.expectedAcceptanceDate()), yuan(project.previousYearExecutedCents()),
                yuan(project.projectAmountCents()), yuan(project.approvalAmountCents()), yuan(project.quarterOneTotalCents()),
                yuan(project.quarterTwoTotalCents()), yuan(project.quarterThreeTotalCents()), yuan(project.quarterFourTotalCents()),
                value(project.budgetAmountDescription()), yuan(project.fixedAssetBudgetExcludingTaxCents()),
                value(project.fixedAssetBudgetDescription()), yuan(project.fixedAssetExecutedCents()), value(project.remarks()),
                Boolean.toString(project.active()), detail == null ? "" : Integer.toString(detail.contractFiscalYear()),
                detail == null ? "" : detail.contractId().toString(), detail == null ? "" : detail.paymentStatusCode(),
                detail == null ? "" : value(detail.paymentDate()), detail == null ? "" : yuan(detail.paymentAmountCents()),
                detail == null ? "" : yuan(detail.writeOffAmountCents()), detail == null ? "" : value(detail.writeOffDate()),
                detail == null ? "" : value(detail.executionRemarks()), detail == null ? "" : detail.id().toString(),
                detail == null ? "" : Long.toString(detail.version()), detail == null ? "" : Boolean.toString(detail.active()),
                value(project.departmentId()), value(project.businessGroupId()), value(project.businessGroupName()),
                value(project.ownerId()), value(project.ownerName()), project.id().toString(), Long.toString(project.version()));
    }

    private static ImportTemplate resolveTemplate(ImportTemplate.Module module, Integer version) {
        try {
            return ImportTemplate.forDownload(module, version);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "IMPORT_TEMPLATE_VERSION_UNSUPPORTED");
        }
    }

    private List<String> contractV2Row(ContractSheetItem contract) {
        return List.of(contract.contractNumber(), contract.name(), Boolean.toString(contract.active()), value(contract.counterparty()),
                value(contract.signedDate()), value(contract.effectiveStartDate()), value(contract.expirationDate()), yuan(contract.totalAmountCents()),
                yuan(contract.payableAmountCents()), value(contract.archiveStatusCode()), value(contract.contractStatusCode()),
                value(contract.autoRenewCode()), value(contract.exposureCode()), value(contract.accrualStatusCode()), yuan(contract.lastYearAccrualCents()),
                yuan(contract.currentYearAccrualCents()), yuan(contract.currentYearBudgetCents()), yuan(contract.writeOffAmountCents()),
                value(contract.procurementMajorCode()), value(contract.procurementMinorCode()), value(contract.procurementFiveCode()), value(contract.tb1Code()),
                value(contract.tb2Code()), value(contract.tb3Code()), value(contract.departmentId()), value(contract.businessGroupId()),
                value(contract.ownerId()), contract.id().toString(), Long.toString(contract.version()));
    }

    private List<String> contractV3Row(ContractSheetItem contract, ContractExecutionLine line) {
        ContractMainDetails details = contract.details();
        ContractClauseTerms clause = line == null ? null : line.clause();
        return List.of(
                contract.contractNumber(), contract.name(), Boolean.toString(contract.active()), value(contract.counterparty()),
                value(contract.signedDate()), value(contract.effectiveStartDate()), value(contract.expirationDate()),
                yuan(contract.totalAmountCents()), value(contract.archiveStatusCode()), value(contract.contractStatusCode()),
                value(contract.autoRenewCode()), value(contract.exposureCode()), value(contract.procurementMajorCode()),
                value(contract.procurementMinorCode()), value(contract.procurementFiveCode()), value(contract.tb1Code()),
                value(contract.tb2Code()), value(contract.tb3Code()), value(contract.departmentId()), value(contract.businessGroupId()),
                value(contract.ownerId()), details == null ? "" : value(details.vendorGroupName()),
                details == null ? "" : value(details.projectOwnerName()), details == null ? "" : value(details.handlerName()),
                details == null ? "" : value(details.signatoryName()), details == null ? "" : value(details.originalCopyCount()),
                details == null ? "" : yuan(details.exposureAmountCents()),
                details == null ? "" : yuan(details.executedExposureAmountCents()),
                details == null ? "" : value(details.requestDepartmentId()), details == null ? "" : value(details.costDepartmentId()),
                details == null ? "" : value(details.remarks()), line == null ? "" : Integer.toString(line.sortOrder()),
                clause == null ? "" : value(clause.text()), clause == null ? "" : yuan(clause.payableAmountCents()),
                clause == null ? "" : value(clause.accrualStatus()), clause == null ? "" : value(clause.accrualDate()),
                clause == null ? "" : yuan(clause.accrualAmountCents()), clause == null ? "" : value(clause.paymentStatus()),
                clause == null ? "" : value(clause.paymentDate()), line == null ? "" : yuan(line.taxIncludedAmountCents()),
                line == null ? "" : yuan(line.taxExcludedAmountCents()), line == null ? "" : Boolean.toString(line.active()),
                line == null ? "" : line.id().toString(), line == null ? "" : Long.toString(line.version()),
                contract.id().toString(), Long.toString(contract.version()));
    }

    private List<String> businessBudgetRow(BudgetProjectItem project, BudgetContractDetailItem detail) {
        return List.of(Integer.toString(project.year()), dictionaryLabel(project.primaryCategoryCode(), "BUDGET_CATEGORY"),
                dictionaryLabel(project.secondaryCategoryCode(), "BUDGET_CATEGORY"), project.projectName(),
                dictionaryLabel(project.itCategoryCode(), "BUDGET_IT_CATEGORY"), value(project.businessGroupName()),
                value(project.ownerName()), dictionaryLabel(project.stockStatusCode(), "BUDGET_STOCK_STATUS"),
                value(project.projectStartDate()), value(project.expectedAcceptanceDate()),
                yuanFixed(project.previousYearExecutedCents()), yuanFixed(project.projectAmountCents()),
                yuanFixed(project.approvalAmountCents()), yuanFixed(project.annualExpectedExpenditureCents()),
                yuanFixed(project.quarterOneTotalCents()), yuanFixed(project.quarterTwoTotalCents()),
                yuanFixed(project.quarterThreeTotalCents()), yuanFixed(project.quarterFourTotalCents()),
                value(project.budgetAmountDescription()), yuanFixed(project.fixedAssetBudgetExcludingTaxCents()),
                value(project.fixedAssetBudgetDescription()), yuanFixed(project.fixedAssetExecutedCents()),
                detail == null ? "" : Integer.toString(detail.contractFiscalYear()), detail == null ? "" : value(detail.contractNumber()),
                detail == null ? "" : value(detail.contractName()),
                detail == null ? "" : dictionaryLabel(detail.paymentStatusCode(), "BUDGET_PAYMENT_STATUS"),
                detail == null ? "" : value(detail.paymentDate()), detail == null ? "" : yuanFixed(detail.paymentAmountCents()),
                detail == null ? "" : yuanFixed(detail.includedInAnnualBudgetCents()),
                detail == null ? "" : yuanFixed(detail.writeOffAmountCents()), detail == null ? "" : value(detail.writeOffDate()),
                detail == null ? "" : value(detail.executionRemarks()), value(project.remarks()));
    }

    private List<String> businessContractRow(ContractSheetItem contract, ContractExecutionLine line) {
        ContractMainDetails details = contract.details();
        ContractClauseTerms clause = line == null ? null : line.clause();
        return List.of(contract.contractNumber(), contract.name(), Integer.toString(contract.year()), value(contract.counterparty()),
                details == null ? "" : value(details.vendorGroupName()), details == null ? "" : value(details.projectOwnerName()),
                value(contract.signedDate()), yuanFixed(contract.totalAmountCents()), clause == null ? "" : value(clause.text()),
                clause == null ? "" : yuanFixed(clause.payableAmountCents()), clause == null ? "" : accrualLabel(clause.accrualStatus()),
                clause == null ? "" : value(clause.accrualDate()), clause == null ? "" : yuanFixed(clause.accrualAmountCents()),
                clause == null ? "" : clausePaymentLabel(clause.paymentStatus()), clause == null ? "" : value(clause.paymentDate()),
                line == null ? "" : yuanFixed(line.taxIncludedAmountCents()), line == null ? "" : yuanFixed(line.taxExcludedAmountCents()),
                line == null ? "" : yuanFixed(line.inputTaxAmountCents()), value(contract.expirationDate()),
                details == null ? "" : value(details.handlerName()), details == null ? "" : value(details.signatoryName()),
                dictionaryLabel(contract.autoRenewCode(), "CONTRACT_AUTO_RENEW"),
                dictionaryLabel(contract.archiveStatusCode(), "CONTRACT_ARCHIVE_STATUS"),
                dictionaryLabel(contract.contractStatusCode(), "CONTRACT_STATUS"),
                details == null ? "" : value(details.originalCopyCount()), dictionaryLabel(contract.exposureCode(), "CONTRACT_EXPOSURE"),
                details == null ? "" : yuanFixed(details.exposureAmountCents()),
                details == null ? "" : yuanFixed(details.executedExposureAmountCents()),
                details == null ? "" : value(details.requestDepartmentId()), details == null ? "" : value(details.costDepartmentId()),
                details == null ? "" : value(details.remarks()),
                dictionaryLabel(contract.procurementMajorCode(), "CONTRACT_PROCUREMENT_MAJOR"),
                dictionaryLabel(contract.procurementMinorCode(), "CONTRACT_PROCUREMENT_MINOR"),
                dictionaryLabel(contract.procurementFiveCode(), "CONTRACT_PROCUREMENT_FIVE"),
                dictionaryLabel(contract.tb1Code(), "CONTRACT_TB1"), dictionaryLabel(contract.tb2Code(), "CONTRACT_TB2"),
                dictionaryLabel(contract.tb3Code(), "CONTRACT_TB3"));
    }

    private String dictionaryLabel(String code, String type) {
        if (code == null || code.isBlank()) return "";
        try {
            return dictionaries.resolveHistorical(code, type).labelRaw();
        } catch (BusinessException unavailable) {
            return "历史值（待维护）";
        }
    }

    private static String accrualLabel(ContractClauseTerms.AccrualStatus status) {
        if (status == null) return "";
        return status == ContractClauseTerms.AccrualStatus.ACCRUED ? "已计提" : "已支付";
    }

    private static String clausePaymentLabel(ContractClauseTerms.ClausePaymentStatus status) {
        if (status == null) return "";
        return switch (status) {
            case PAID -> "已支付";
            case ACCRUED -> "已计提";
            case NOT_REQUIRED -> "无需支付";
        };
    }

    private static String wan(MoneyCents amount) { return amount == null ? "" : decimal(amount.value(), 6); }
    private static String yuan(MoneyCents amount) { return amount == null ? "" : decimal(amount.value(), 2); }
    private static String yuanFixed(MoneyCents amount) { return amount == null ? "" : BigDecimal.valueOf(amount.value(), 2).setScale(2).toPlainString(); }
    private static String decimal(long cents, int scale) { return BigDecimal.valueOf(cents, scale).stripTrailingZeros().toPlainString(); }
    private static String value(Object value) { return value == null ? "" : value.toString(); }

    /** Holds a random temporary file and the export-concurrency lease until the HTTP copy completes. */
    public static final class ExportFile implements AutoCloseable {
        private final Path path;
        private final Semaphore slots;
        private final AtomicBoolean closed = new AtomicBoolean();

        private ExportFile(Path path, Semaphore slots) {
            this.path = path;
            this.slots = slots;
        }

        public void writeTo(OutputStream output) throws IOException {
            try {
                Files.copy(path, output);
            } finally {
                close();
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                path.toFile().deleteOnExit();
            } finally {
                slots.release();
            }
        }
    }
}

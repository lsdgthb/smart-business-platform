package com.smartbusiness.platform.importexport;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import com.smartbusiness.platform.dictionary.DictionaryItem;
import com.smartbusiness.platform.dictionary.DictionaryResolver;
import org.apache.poi.ss.util.CellReference;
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
        List<XlsxCodec.BusinessColumn> columns = budgetBusinessColumns(year);
        Map<String, String> expenseLabels = expenseByPrimaryCategory();
        int[] serial = {0};
        return generateBusiness("年度预算表", columns, sink -> {
            String cursor = null;
            do {
                var page = budgets.query(year, 100, cursor);
                for (BudgetProjectItem project : page.items()) {
                    List<BudgetContractDetailItem> details = project.contractDetails().stream()
                            .filter(BudgetContractDetailItem::active).toList();
                    if (details.isEmpty()) sink.write(businessBudgetRow(columns, expenseLabels, ++serial[0], project, null));
                    else for (BudgetContractDetailItem detail : details) sink.write(businessBudgetRow(columns, expenseLabels, ++serial[0], project, detail));
                }
                cursor = page.page().nextCursor();
            } while (cursor != null);
        });
    }

    /** 表头顺序与页面明细表（budgetDetailColumnDefs）一致，仅去掉纯交互的“操作”列。 */
    private List<XlsxCodec.BusinessColumn> budgetBusinessColumns(int year) {
        return List.of(
                XlsxCodec.BusinessColumn.text("行序号"),
                XlsxCodec.BusinessColumn.dropdown("费用大类", dictionaryLabelsAt("BUDGET_CATEGORY", year, 1)),
                XlsxCodec.BusinessColumn.dropdown("项目一级分类", dictionaryLabelsAt("BUDGET_CATEGORY", year, 2)),
                XlsxCodec.BusinessColumn.dropdown("项目二级分类", dictionaryLabelsAt("BUDGET_CATEGORY", year, 3)),
                XlsxCodec.BusinessColumn.text("项目/事项名称"),
                XlsxCodec.BusinessColumn.text("项目内容"),
                XlsxCodec.BusinessColumn.dropdown("信息科技投入", TECH_INVESTMENT_OPTIONS),
                XlsxCodec.BusinessColumn.dropdown("组别", BUSINESS_GROUP_NAMES),
                XlsxCodec.BusinessColumn.text("负责人"),
                XlsxCodec.BusinessColumn.dropdown("存量/新增", dictionaryLabelsAt("BUDGET_STOCK_STATUS", year, 1)),
                XlsxCodec.BusinessColumn.text("上一年度已执行金额"),
                XlsxCodec.BusinessColumn.text("项目金额"),
                XlsxCodec.BusinessColumn.text("立项金额"),
                XlsxCodec.BusinessColumn.text("本年度预计支出"),
                XlsxCodec.BusinessColumn.text("一季度"),
                XlsxCodec.BusinessColumn.text("二季度"),
                XlsxCodec.BusinessColumn.text("三季度"),
                XlsxCodec.BusinessColumn.text("四季度"),
                XlsxCodec.BusinessColumn.text("预算金额说明"),
                XlsxCodec.BusinessColumn.dropdown("领域分类", dictionaryLabelsAt("BUDGET_IT_CATEGORY", year, 1)),
                XlsxCodec.BusinessColumn.text("固定资产预算金额（不含税）"),
                XlsxCodec.BusinessColumn.text("固定资产预算说明"),
                XlsxCodec.BusinessColumn.text("固定资产执行金额"),
                XlsxCodec.BusinessColumn.text("备注"),
                XlsxCodec.BusinessColumn.text("合同编号"),
                XlsxCodec.BusinessColumn.text("合同名称"),
                XlsxCodec.BusinessColumn.dropdown("支付状态", dictionaryLabelsAt("BUDGET_PAYMENT_STATUS", year, 1)),
                XlsxCodec.BusinessColumn.text("支付日期"),
                XlsxCodec.BusinessColumn.text("支付金额（含税）"),
                XlsxCodec.BusinessColumn.text("税额"),
                XlsxCodec.BusinessColumn.text("支付金额（不含税）"),
                XlsxCodec.BusinessColumn.text("核销金额"),
                XlsxCodec.BusinessColumn.text("核销时间"),
                XlsxCodec.BusinessColumn.text("纳入当年预算金额"),
                XlsxCodec.BusinessColumn.text("预算执行备注"));
    }

    public ExportFile exportBusinessContracts(int year) {
        List<XlsxCodec.BusinessColumn> columns = contractBusinessColumns(year);
        int[] serial = {0};
        return generateBusiness("合同履约表", columns, sink -> {
            String cursor = null;
            do {
                var page = contracts.query(year, new ContractSheetQuery(cursor, 100, List.of(), List.of()));
                for (ContractSheetItem contract : page.items()) {
                    List<ContractExecutionLine> lines = contract.executionLines().stream()
                            .filter(ContractExecutionLine::active).toList();
                    if (lines.isEmpty()) sink.write(businessContractRow(columns, ++serial[0], contract, null));
                    else for (ContractExecutionLine line : lines) sink.write(businessContractRow(columns, ++serial[0], contract, line));
                }
                cursor = page.page().nextCursor();
            } while (cursor != null);
        });
    }

    /** 表头顺序与页面合同表（buildContractColumnDefs）一致，仅去掉纯交互的“操作”列。 */
    private List<XlsxCodec.BusinessColumn> contractBusinessColumns(int year) {
        return List.of(
                XlsxCodec.BusinessColumn.text("序号"),
                XlsxCodec.BusinessColumn.text("合同编号"),
                XlsxCodec.BusinessColumn.text("合同名称"),
                XlsxCodec.BusinessColumn.text("合同年度"),
                XlsxCodec.BusinessColumn.text("厂商"),
                XlsxCodec.BusinessColumn.text("最新厂商名称/集团名称/简称"),
                XlsxCodec.BusinessColumn.text("项目负责人"),
                XlsxCodec.BusinessColumn.text("签署日期"),
                XlsxCodec.BusinessColumn.text("合同总价款"),
                XlsxCodec.BusinessColumn.text("支付条款"),
                XlsxCodec.BusinessColumn.text("应付金额"),
                XlsxCodec.BusinessColumn.dropdown("已计提状态", CONTRACT_ACCRUAL_STATUSES),
                XlsxCodec.BusinessColumn.text("计提时间"),
                XlsxCodec.BusinessColumn.text("计提金额（含税）"),
                XlsxCodec.BusinessColumn.text("税额"),
                XlsxCodec.BusinessColumn.text("计提金额（不含税）"),
                XlsxCodec.BusinessColumn.dropdown("支付状态", CONTRACT_CLAUSE_PAYMENT_STATUSES),
                XlsxCodec.BusinessColumn.text("支付日期"),
                XlsxCodec.BusinessColumn.text("支付金额（含税）"),
                XlsxCodec.BusinessColumn.text("税额"),
                XlsxCodec.BusinessColumn.text("支付金额（不含税）"),
                XlsxCodec.BusinessColumn.text("合同到期时间"),
                XlsxCodec.BusinessColumn.text("经办人"),
                XlsxCodec.BusinessColumn.text("合同签署人"),
                XlsxCodec.BusinessColumn.dropdown("是否自动续签", dictionaryLabelsAt("CONTRACT_AUTO_RENEW", year, 1)),
                XlsxCodec.BusinessColumn.dropdown("归档状态", dictionaryLabelsAt("CONTRACT_ARCHIVE_STATUS", year, 1)),
                XlsxCodec.BusinessColumn.dropdown("合同状态", dictionaryLabelsAt("CONTRACT_STATUS", year, 1)),
                XlsxCodec.BusinessColumn.text("原件份数"),
                XlsxCodec.BusinessColumn.dropdown("是否敞口", dictionaryLabelsAt("CONTRACT_EXPOSURE", year, 1)),
                XlsxCodec.BusinessColumn.text("敞口金额"),
                XlsxCodec.BusinessColumn.text("累计执行敞口金额"),
                XlsxCodec.BusinessColumn.text("请购部门"),
                XlsxCodec.BusinessColumn.text("费用归口部门"),
                XlsxCodec.BusinessColumn.text("备注"),
                XlsxCodec.BusinessColumn.dropdown("领域分类", IT_DOMAIN_OPTIONS),
                XlsxCodec.BusinessColumn.dropdown("信息科技投入", TECH_INVESTMENT_OPTIONS));
    }

    private ExportFile generate(ImportTemplate template, XlsxCodec.RowProducer producer) {
        return generateFile(output -> codec.write(template, bounded(producer), output));
    }

    private ExportFile generateBusiness(String sheetName, List<XlsxCodec.BusinessColumn> columns, XlsxCodec.BusinessRowProducer producer) {
        return generateFile(output -> codec.writeBusiness(sheetName, columns, boundedBusiness(producer), output));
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

    static XlsxCodec.BusinessRowProducer boundedBusiness(XlsxCodec.BusinessRowProducer producer) {
        return boundedBusiness(producer, MAX_EXPORT_ROWS, System.nanoTime() + MAX_EXPORT_NANOS);
    }

    /** Same row and time guards as the template export, applied to typed business cells. */
    static XlsxCodec.BusinessRowProducer boundedBusiness(XlsxCodec.BusinessRowProducer producer, int maxRows, long deadline) {
        int[] count = {0};
        return sink -> {
            requireDeadline(deadline);
            producer.produce(cells -> {
                requireDeadline(deadline);
                if (count[0] >= maxRows) {
                    throw new BusinessException(HttpStatus.PAYLOAD_TOO_LARGE, "EXPORT_ROW_LIMIT_EXCEEDED");
                }
                sink.write(cells);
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
                // 六个分类字段已下线；模板列保留以兼容历史工作簿，导出置空。
                "", "", "", "", "", "", value(contract.departmentId()), value(contract.businessGroupId()),
                value(contract.ownerId()), contract.id().toString(), Long.toString(contract.version()));
    }

    private List<String> contractV3Row(ContractSheetItem contract, ContractExecutionLine line) {
        ContractMainDetails details = contract.details();
        ContractClauseTerms clause = line == null ? null : line.clause();
        return List.of(
                contract.contractNumber(), contract.name(), Boolean.toString(contract.active()), value(contract.counterparty()),
                value(contract.signedDate()), value(contract.effectiveStartDate()), value(contract.expirationDate()),
                yuan(contract.totalAmountCents()), value(contract.archiveStatusCode()), value(contract.contractStatusCode()),
                value(contract.autoRenewCode()), value(contract.exposureCode()), "", "", "", "", "", "",
                value(contract.departmentId()), value(contract.businessGroupId()),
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

    private List<XlsxCodec.BusinessCell> businessBudgetRow(List<XlsxCodec.BusinessColumn> columns,
            Map<String, String> expenseLabels, int serial, BudgetProjectItem project, BudgetContractDetailItem detail) {
        String quarters = letter(columns, "一季度") + "{row}:" + letter(columns, "四季度") + "{row}";
        String payment = letter(columns, "支付金额（含税）");
        String tax = letter(columns, "税额");
        String writeOff = letter(columns, "核销金额");
        return List.of(
                whole((long) serial),
                text(expenseLabels.getOrDefault(project.primaryCategoryCode(), "")),
                text(dictionaryLabel(project.primaryCategoryCode(), "BUDGET_CATEGORY")),
                text(dictionaryLabel(project.secondaryCategoryCode(), "BUDGET_CATEGORY")),
                text(project.projectName()),
                text(project.projectContent()),
                text(project.techInvestmentType()),
                text(project.businessGroupName()),
                text(project.ownerName()),
                text(dictionaryLabel(project.stockStatusCode(), "BUDGET_STOCK_STATUS")),
                money(project.previousYearExecutedCents()),
                money(project.projectAmountCents()),
                money(project.approvalAmountCents()),
                // 本年度预计支出 = 四个季度之和，与页面公式保持一致，改季度金额即自动重算。
                formula("=IF(COUNT(" + quarters + ")=0,\"\",SUM(" + quarters + "))"),
                money(project.quarterOneTotalCents()),
                money(project.quarterTwoTotalCents()),
                money(project.quarterThreeTotalCents()),
                money(project.quarterFourTotalCents()),
                text(project.budgetAmountDescription()),
                text(dictionaryLabel(project.itCategoryCode(), "BUDGET_IT_CATEGORY")),
                money(project.fixedAssetBudgetExcludingTaxCents()),
                text(project.fixedAssetBudgetDescription()),
                money(project.fixedAssetExecutedCents()),
                text(project.remarks()),
                text(detail == null ? null : detail.contractNumber()),
                text(detail == null ? null : detail.contractName()),
                text(detail == null ? null : dictionaryLabel(detail.paymentStatusCode(), "BUDGET_PAYMENT_STATUS")),
                date(detail == null ? null : detail.paymentDate()),
                money(detail == null ? null : detail.paymentAmountCents()),
                money(detail == null ? null : detail.taxAmountCents()),
                // 支付金额（不含税）= 支付金额（含税）− 税额，缺税额时按 0 处理且不小于 0。
                formula("=IF(ISNUMBER(" + payment + "{row}),MAX(0," + payment + "{row}-" + tax + "{row}),\"\")"),
                money(detail == null ? null : detail.writeOffAmountCents()),
                date(detail == null ? null : detail.writeOffDate()),
                // 纳入当年预算金额 = 支付金额（含税）− 核销金额。
                formula("=IF(ISNUMBER(" + payment + "{row})," + payment + "{row}-" + writeOff + "{row},\"\")"),
                text(detail == null ? null : detail.executionRemarks()));
    }

    private List<XlsxCodec.BusinessCell> businessContractRow(List<XlsxCodec.BusinessColumn> columns, int serial,
            ContractSheetItem contract, ContractExecutionLine line) {
        ContractMainDetails details = contract.details();
        ContractClauseTerms clause = line == null ? null : line.clause();
        String accrualAmount = letter(columns, "计提金额（含税）");
        String accrualTax = letter(columns, "税额", 0);
        String paidAmount = letter(columns, "支付金额（含税）");
        String paidTax = letter(columns, "税额", 1);
        return List.of(
                whole((long) serial),
                text(contract.contractNumber()),
                text(contract.name()),
                whole((long) contract.year()),
                text(contract.counterparty()),
                text(details == null ? null : details.vendorGroupName()),
                text(details == null ? null : details.projectOwnerName()),
                date(contract.signedDate()),
                money(contract.totalAmountCents()),
                text(clause == null ? null : clause.text()),
                money(clause == null ? null : clause.payableAmountCents()),
                text(clause == null ? null : accrualLabel(clause.accrualStatus())),
                date(clause == null ? null : clause.accrualDate()),
                money(clause == null ? null : clause.accrualAmountCents()),
                money(clause == null ? null : clause.accrualTaxAmountCents()),
                // 计提金额（不含税）= 计提金额（含税）− 计提税额。
                formula("=IF(ISNUMBER(" + accrualAmount + "{row}),MAX(0," + accrualAmount + "{row}-" + accrualTax + "{row}),\"\")"),
                text(clause == null ? null : clausePaymentLabel(clause.paymentStatus())),
                date(clause == null ? null : clause.paymentDate()),
                money(line == null ? null : line.taxIncludedAmountCents()),
                money(line == null ? null : line.inputTaxAmountCents()),
                // 支付金额（不含税）= 支付金额（含税）− 税额。
                formula("=IF(ISNUMBER(" + paidAmount + "{row}),MAX(0," + paidAmount + "{row}-" + paidTax + "{row}),\"\")"),
                date(contract.expirationDate()),
                text(details == null ? null : details.handlerName()),
                text(details == null ? null : details.signatoryName()),
                text(dictionaryLabel(contract.autoRenewCode(), "CONTRACT_AUTO_RENEW")),
                text(dictionaryLabel(contract.archiveStatusCode(), "CONTRACT_ARCHIVE_STATUS")),
                text(dictionaryLabel(contract.contractStatusCode(), "CONTRACT_STATUS")),
                whole(details == null ? null : details.originalCopyCount()),
                text(dictionaryLabel(contract.exposureCode(), "CONTRACT_EXPOSURE")),
                money(details == null ? null : details.exposureAmountCents()),
                money(details == null ? null : details.executedExposureAmountCents()),
                // 部门暂无名称来源（库中只存 UUID），与页面一致保留标识值。
                text(details == null ? null : value(details.requestDepartmentId())),
                text(details == null ? null : value(details.costDepartmentId())),
                text(details == null ? null : details.remarks()),
                text(contract.itDomainCategory()),
                text(contract.techInvestmentType()));
    }

    private static final List<String> BUSINESS_GROUP_NAMES = List.of("数字租赁组", "AI应用组", "数据组", "应用运维组", "pmo组", "保障组");
    private static final List<String> TECH_INVESTMENT_OPTIONS = List.of(
            "1-基础设施建设投入", "2-电子设备采购投入", "3-软件采购投入", "4-系统开发项目投入",
            "5-系统运维投入", "6-信息科技咨询投入", "7-信息科技人力资源费用", "8-其他投入");
    private static final List<String> IT_DOMAIN_OPTIONS = List.of(
            "信创替代建设", "基础设施运维", "（邮电、公杂）", "信息安全", "系统运维与工具", "IT治理", "数据能力建设");
    private static final List<String> CONTRACT_ACCRUAL_STATUSES = List.of("已计提", "已支付");
    private static final List<String> CONTRACT_CLAUSE_PAYMENT_STATUSES = List.of("已支付", "已计提", "无需支付");

    /** Labels of one depth of a hierarchical dictionary; depth 1 is the root level. */
    private List<String> dictionaryLabelsAt(String type, int year, int depth) {
        try {
            List<String> parents = new ArrayList<>();
            parents.add(null);
            for (int level = 1; level <= depth; level++) {
                List<DictionaryItem> collected = new ArrayList<>();
                for (String parent : parents) collected.addAll(dictionaries.activeCandidates(type, year, parent));
                if (level == depth) {
                    return collected.stream().map(DictionaryItem::labelRaw)
                            .filter(label -> label != null && !label.isBlank()).distinct().toList();
                }
                parents = collected.stream().map(DictionaryItem::code).distinct().toList();
            }
            return List.of();
        } catch (BusinessException unavailable) {
            return List.of();
        }
    }

    /** 一级分类 → 费用大类标签，取自字典里一级分类的父项，避免与页面各写一份映射表。 */
    private Map<String, String> expenseByPrimaryCategory() {
        List<DictionaryItem> items = dictionaries.allItems("BUDGET_CATEGORY");
        Map<String, DictionaryItem> byCode = new HashMap<>();
        items.forEach(item -> byCode.put(item.code(), item));
        Map<String, String> mapping = new HashMap<>();
        for (DictionaryItem primary : items) {
            DictionaryItem expense = byCode.get(primary.parentCode());
            if (expense != null) mapping.put(primary.code(), expense.labelRaw());
        }
        return Map.copyOf(mapping);
    }

    /** Excel column letter of a business export header; {@code occurrence} disambiguates repeated titles. */
    private static String letter(List<XlsxCodec.BusinessColumn> columns, String header, int occurrence) {
        int seen = 0;
        for (int index = 0; index < columns.size(); index++) {
            if (columns.get(index).header().equals(header) && seen++ == occurrence) {
                return CellReference.convertNumToColString(index);
            }
        }
        throw new IllegalStateException("Business export column not found: " + header);
    }

    private static String letter(List<XlsxCodec.BusinessColumn> columns, String header) {
        return letter(columns, header, 0);
    }

    private static XlsxCodec.BusinessCell text(String value) {
        return XlsxCodec.BusinessCell.text(value);
    }

    private static XlsxCodec.BusinessCell date(java.time.LocalDate value) {
        return XlsxCodec.BusinessCell.date(value);
    }

    private static XlsxCodec.BusinessCell money(MoneyCents amount) {
        return XlsxCodec.BusinessCell.cents(amount == null ? null : amount.value());
    }

    private static XlsxCodec.BusinessCell whole(Number value) {
        return XlsxCodec.BusinessCell.whole(value == null ? null : value.longValue());
    }

    private static XlsxCodec.BusinessCell formula(String template) {
        return XlsxCodec.BusinessCell.formula(template);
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

package com.smartbusiness.platform.importexport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.smartbusiness.platform.importexport.ImportTemplate.Module;

/**
 * 中文表头版（V4）工作簿与内部字段键之间的对照表，同时供导出模板和导入解析使用，避免两处各写一份表头。
 *
 * <p>表头按页面顺序排列；{@code key == null} 的列只做展示（行序号、费用大类、公式列等），导入时忽略。
 * {@code root == true} 的列属于分组字段，空白时沿用上一行的值，对应页面上合并展示的多行一组。
 */
public final class BusinessImportLayout {

    /** 单元格到内部值的读法。字典列的标签→代码转换在导入服务端完成，这里只保留原样文本。 */
    public enum Kind { TEXT, MONEY, DATE, INTEGER, DICTIONARY, ENUM, CONTRACT_REFERENCE, SERIAL, IGNORE }

    /** One displayed column of a business workbook. */
    public record Column(String header, String key, Kind kind, String dictionaryType, Map<String, String> enumValues, boolean root) {
        public static Column of(String header, String key, Kind kind) {
            return new Column(header, key, kind, null, Map.of(), true);
        }

        public static Column of(String header, String key, Kind kind, boolean root) {
            return new Column(header, key, kind, null, Map.of(), root);
        }

        public static Column dictionary(String header, String key, String type, boolean root) {
            return new Column(header, key, Kind.DICTIONARY, type, Map.of(), root);
        }

        public static Column enumeration(String header, String key, Map<String, String> values, boolean root) {
            return new Column(header, key, Kind.ENUM, null, values, root);
        }

        public static Column ignored(String header) {
            return new Column(header, null, Kind.IGNORE, null, Map.of(), true);
        }
    }

    /** 页面「已计提状态」下拉文案 → 领域枚举值。 */
    public static final Map<String, String> ACCRUAL_STATUS_LABELS = Map.of("已计提", "ACCRUED", "已支付", "PAID");
    /** 页面「支付状态」下拉文案 → 领域枚举值。 */
    public static final Map<String, String> CLAUSE_PAYMENT_STATUS_LABELS = Map.of("已支付", "PAID", "已计提", "ACCRUED", "无需支付", "NOT_REQUIRED");

    private final Module module;
    private final ImportTemplate template;
    private final List<Column> columns;

    private BusinessImportLayout(Module module, ImportTemplate template, List<Column> columns) {
        this.module = module;
        this.template = template;
        this.columns = List.copyOf(columns);
    }

    public static BusinessImportLayout of(Module module) {
        return module == Module.BUDGET ? budget() : contract();
    }

    public Module module() {
        return module;
    }

    public ImportTemplate template() {
        return template;
    }

    public List<String> headers() {
        return columns.stream().map(Column::header).toList();
    }

    /** 预算表：表头与页面明细表一致；明细列（合同起）不参与沿用上一行。 */
    public static BusinessImportLayout budget() {
        List<Column> columns = new ArrayList<>();
        columns.add(new Column("行序号", null, Kind.SERIAL, null, Map.of(), false));
        columns.add(new Column("费用大类", null, Kind.IGNORE, null, Map.of(), true));
        columns.add(Column.dictionary("项目一级分类", "primaryCategoryCode", "BUDGET_CATEGORY", true));
        columns.add(Column.dictionary("项目二级分类", "secondaryCategoryCode", "BUDGET_CATEGORY", true));
        columns.add(Column.of("项目/事项名称", "projectName", Kind.TEXT));
        columns.add(Column.of("项目内容", "projectContent", Kind.TEXT));
        columns.add(Column.of("信息科技投入", "techInvestmentType", Kind.TEXT));
        columns.add(Column.of("组别", "businessGroupName", Kind.TEXT));
        columns.add(Column.of("负责人", "ownerName", Kind.TEXT));
        columns.add(Column.dictionary("存量/新增", "stockStatusCode", "BUDGET_STOCK_STATUS", true));
        columns.add(Column.of("上一年度已执行金额", "previousYearExecuted", Kind.MONEY));
        columns.add(Column.of("项目金额", "projectAmount", Kind.MONEY));
        columns.add(Column.of("立项金额", "approvalAmount", Kind.MONEY));
        columns.add(new Column("本年度预计支出", null, Kind.IGNORE, null, Map.of(), true));
        columns.add(Column.of("一季度", "quarterOneTotal", Kind.MONEY));
        columns.add(Column.of("二季度", "quarterTwoTotal", Kind.MONEY));
        columns.add(Column.of("三季度", "quarterThreeTotal", Kind.MONEY));
        columns.add(Column.of("四季度", "quarterFourTotal", Kind.MONEY));
        columns.add(Column.of("预算金额说明", "budgetAmountDescription", Kind.TEXT));
        columns.add(Column.dictionary("领域分类", "itCategoryCode", "BUDGET_IT_CATEGORY", true));
        columns.add(Column.of("固定资产预算金额（不含税）", "fixedAssetBudgetExcludingTax", Kind.MONEY));
        columns.add(Column.of("固定资产预算说明", "fixedAssetBudgetDescription", Kind.TEXT));
        columns.add(Column.of("固定资产执行金额", "fixedAssetExecuted", Kind.MONEY));
        columns.add(Column.of("备注", "remarks", Kind.TEXT));
        columns.add(new Column("合同编号", "contractNumber", Kind.CONTRACT_REFERENCE, null, Map.of(), false));
        columns.add(new Column("合同名称", null, Kind.IGNORE, null, Map.of(), false));
        columns.add(Column.dictionary("支付状态", "paymentStatusCode", "BUDGET_PAYMENT_STATUS", false));
        columns.add(Column.of("支付日期", "paymentDate", Kind.DATE, false));
        columns.add(Column.of("支付金额（含税）", "paymentAmount", Kind.MONEY, false));
        columns.add(Column.of("税额", "taxAmount", Kind.MONEY, false));
        columns.add(new Column("支付金额（不含税）", null, Kind.IGNORE, null, Map.of(), false));
        columns.add(Column.of("核销金额", "writeOffAmount", Kind.MONEY, false));
        columns.add(Column.of("核销时间", "writeOffDate", Kind.DATE, false));
        columns.add(new Column("纳入当年预算金额", null, Kind.IGNORE, null, Map.of(), false));
        columns.add(Column.of("预算执行备注", "executionRemarks", Kind.TEXT, false));
        return new BusinessImportLayout(Module.BUDGET, ImportTemplate.budgetV4(), columns);
    }

    /** 合同表：同一合同的多条支付条款靠“合同编号空白沿用上一行”归组。 */
    public static BusinessImportLayout contract() {
        List<Column> columns = new ArrayList<>();
        columns.add(new Column("序号", null, Kind.SERIAL, null, Map.of(), false));
        columns.add(Column.of("合同编号", "contractNumber", Kind.TEXT));
        columns.add(Column.of("合同名称", "name", Kind.TEXT));
        columns.add(new Column("合同年度", null, Kind.IGNORE, null, Map.of(), true));
        columns.add(Column.of("厂商", "counterparty", Kind.TEXT));
        columns.add(Column.of("最新厂商名称/集团名称/简称", "vendorGroupName", Kind.TEXT));
        columns.add(Column.of("项目负责人", "projectOwnerName", Kind.TEXT));
        columns.add(Column.of("签署日期", "signedDate", Kind.DATE));
        columns.add(Column.of("合同总价款", "totalAmount", Kind.MONEY));
        columns.add(Column.of("支付条款", "clauseText", Kind.TEXT, false));
        columns.add(Column.of("应付金额", "clausePayableAmount", Kind.MONEY, false));
        columns.add(Column.enumeration("已计提状态", "clauseAccrualStatus", ACCRUAL_STATUS_LABELS, false));
        columns.add(Column.of("计提时间", "clauseAccrualDate", Kind.DATE, false));
        columns.add(Column.of("计提金额（含税）", "clauseAccrualAmount", Kind.MONEY, false));
        columns.add(Column.of("计提税额", "clauseAccrualTaxAmount", Kind.MONEY, false));
        columns.add(new Column("计提金额（不含税）", null, Kind.IGNORE, null, Map.of(), false));
        columns.add(Column.enumeration("支付状态", "clausePaymentStatus", CLAUSE_PAYMENT_STATUS_LABELS, false));
        columns.add(Column.of("支付日期", "clausePaymentDate", Kind.DATE, false));
        columns.add(Column.of("支付金额（含税）", "taxIncludedAmount", Kind.MONEY, false));
        columns.add(Column.of("支付税额", "taxAmount", Kind.MONEY, false));
        columns.add(new Column("支付金额（不含税）", null, Kind.IGNORE, null, Map.of(), false));
        columns.add(Column.of("合同到期时间", "expirationDate", Kind.DATE));
        columns.add(Column.of("经办人", "handlerName", Kind.TEXT));
        columns.add(Column.of("合同签署人", "signatoryName", Kind.TEXT));
        columns.add(Column.dictionary("是否自动续签", "autoRenewCode", "CONTRACT_AUTO_RENEW", true));
        columns.add(Column.dictionary("归档状态", "archiveStatusCode", "CONTRACT_ARCHIVE_STATUS", true));
        columns.add(Column.dictionary("合同状态", "contractStatusCode", "CONTRACT_STATUS", true));
        columns.add(Column.of("原件份数", "originalCopyCount", Kind.INTEGER));
        columns.add(Column.dictionary("是否敞口", "exposureCode", "CONTRACT_EXPOSURE", true));
        columns.add(Column.of("敞口金额", "exposureAmount", Kind.MONEY));
        columns.add(Column.of("累计执行敞口金额", "executedExposureAmount", Kind.MONEY));
        columns.add(new Column("请购部门", null, Kind.IGNORE, null, Map.of(), true));
        columns.add(new Column("费用归口部门", null, Kind.IGNORE, null, Map.of(), true));
        columns.add(Column.of("备注", "remarks", Kind.TEXT));
        columns.add(Column.of("领域分类", "itDomainCategory", Kind.TEXT));
        columns.add(Column.of("信息科技投入", "techInvestmentType", Kind.TEXT));
        return new BusinessImportLayout(Module.CONTRACT, ImportTemplate.contractV4(), columns);
    }

    /**
     * 表头行到列序的映射。缺失任一已映射表头即拒绝整份工作簿，避免半套列被静默当成空值导入。
     * 未识别的多余列（用户自加的备注列）被忽略。
     */
    public Map<String, Integer> indexOf(List<String> headerRow) {
        Map<String, Integer> positions = new LinkedHashMap<>();
        for (int index = 0; index < headerRow.size(); index++) {
            String header = SpreadsheetText.restore(headerRow.get(index)).trim();
            if (!header.isEmpty()) positions.putIfAbsent(header, index);
        }
        for (Column column : columns) {
            if (column.key() != null && !positions.containsKey(column.header())) {
                throw new ImportRejectedException("TEMPLATE_HEADER_MISMATCH");
            }
        }
        return positions;
    }

    /** 非分组列（条款/明细列）的内部键，用于判断一行是否真的带了子记录。 */
    public List<String> childKeys() {
        return columns.stream().filter(column -> column.key() != null && !column.root()).map(Column::key).toList();
    }

    /**
     * 逐行转成内部键值行。整行皆空（模板预铺的空行）跳过；分组主键为空视为“续行”，分组字段沿用上一行；
     * 分组主键出现即视为新的一组，清空继承状态，以免串用上一组的可选字段。
     * 行号与工作簿实际行一致，便于错误报告定位。
     */
    public List<ImportService.StagedCell> stage(List<List<String>> dataRows, Map<String, Integer> positions, int firstExcelRow) {
        String groupKey = module == Module.BUDGET ? "projectName" : "contractNumber";
        List<String> childKeys = childKeys();
        List<ImportService.StagedCell> staged = new ArrayList<>();
        Map<String, String> carried = new LinkedHashMap<>();
        int childOrder = 0;
        for (int index = 0; index < dataRows.size(); index++) {
            List<String> values = dataRows.get(index);
            Map<String, String> raw = new LinkedHashMap<>();
            for (Column column : columns) {
                if (column.key() == null) continue;
                Integer at = positions.get(column.header());
                raw.put(column.key(), at == null || at >= values.size() ? "" : SpreadsheetText.restore(values.get(at)).trim());
            }
            if (raw.values().stream().allMatch(String::isEmpty)) continue;
            boolean continuation = raw.get(groupKey).isEmpty();
            if (!continuation) {
                carried.clear();
                childOrder = 0;
            }
            Map<String, String> row = new LinkedHashMap<>();
            for (Column column : columns) {
                if (column.key() == null) continue;
                String cell = raw.get(column.key());
                if (cell.isEmpty() && continuation) cell = carried.getOrDefault(column.key(), "");
                if (!cell.isEmpty() && column.root()) carried.put(column.key(), cell);
                row.put(column.key(), cell);
            }
            if (module == Module.BUDGET) {
                row.put("modelVersion", "DETAIL");
            } else {
                // 页面上条款顺序是隐式的，模板没有这一列；按组内出现顺序编号，供执行行排序使用。
                if (childKeys.stream().anyMatch(key -> !row.getOrDefault(key, "").isEmpty())) {
                    row.put("executionLineSortOrder", Integer.toString(childOrder++));
                }
            }
            staged.add(new ImportService.StagedCell(firstExcelRow + index, row));
        }
        return staged;
    }
}

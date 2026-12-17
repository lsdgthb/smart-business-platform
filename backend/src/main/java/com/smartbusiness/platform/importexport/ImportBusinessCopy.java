package com.smartbusiness.platform.importexport;

import java.util.Map;

import com.smartbusiness.platform.importexport.ImportModels.Error;

/** Chinese business copy for user-facing import previews and downloadable error reports. */
public final class ImportBusinessCopy {
    private static final Map<String, String> FIELDS = Map.ofEntries(
            Map.entry("projectName", "项目/事项名称"),
            Map.entry("primaryCategoryCode", "项目一级分类"),
            Map.entry("secondaryCategoryCode", "项目二级分类"),
            Map.entry("annualExpectedExpenditure", "本年度预计支出（万元）"),
            Map.entry("projectAmount", "项目金额（元）"),
            Map.entry("approvalAmount", "立项金额（元）"),
            Map.entry("contractFiscalYear", "合同年度"),
            Map.entry("contractId", "关联合同"),
            Map.entry("paymentAmount", "支付金额（元）"),
            Map.entry("writeOffAmount", "核销金额（元）"),
            Map.entry("contractNumber", "合同编号"),
            Map.entry("name", "合同名称"),
            Map.entry("totalAmount", "合同总价款（元）"),
            Map.entry("clauseText", "支付条款"),
            Map.entry("clausePayableAmount", "条款应付金额（元）"),
            Map.entry("clauseAccrualAmount", "计提金额（元）"),
            Map.entry("taxIncludedAmount", "支付金额（含税，元）"),
            Map.entry("taxExcludedAmount", "不含税价（元）"));

    private ImportBusinessCopy() { }

    public static String fieldLabel(String field) {
        if (field == null || field.isBlank()) return "整行";
        return FIELDS.getOrDefault(field, "业务字段");
    }

    public static String message(Error error) {
        return switch (error.code()) {
            case "MONEY_PRECISION_OR_FORMAT_INVALID" -> "金额格式或小数位不符合模板单位要求。";
            case "REQUIRED" -> "必填内容不能为空。";
            case "DATE_INVALID" -> "日期格式不正确，请使用年-月-日。";
            case "DUPLICATE_CONTRACT_IN_BATCH" -> "同一工作簿中出现了重复合同编号。";
            case "BUDGET_CONTRACT_UNAVAILABLE" -> "关联合同不存在、已停用或不在当前权限范围。";
            case "SOURCE_REFERENCE_INCOMPLETE" -> "记录身份信息不完整，请重新导出后编辑。";
            default -> error.message() == null || error.message().isBlank() ? "该行未通过业务检查。" : error.message();
        };
    }
}

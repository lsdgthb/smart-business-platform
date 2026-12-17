package com.smartbusiness.platform.reporting.domain;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.smartbusiness.platform.common.api.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The complete, explicit reporting allow-list. A request names an identifier only; it can never
 * supply a table, expression, aggregate, column, function, or SQL operator.
 */
@Component
public final class MetricRegistry {

    private final Map<MetricId, MetricDefinition> definitions;

    public MetricRegistry() {
        Map<MetricId, MetricDefinition> registered = new EnumMap<>(MetricId.class);
        register(registered, MetricId.BUDGET_ANNUAL_EXPECTED, MetricPlan.BUDGET_ANNUAL_EXPECTED, "BUDGET_VIEW",
                MetricDimension.NONE, Set.of(MetricDimension.NONE, MetricDimension.PRIMARY_CATEGORY), Set.of(MetricFilterField.PRIMARY_CATEGORY),
                "新版预算按有效合同明细支付金额汇总，历史预算保留项目根年度预计；每个项目只计一次",
                List.of("budget_project", "budget_contract_detail"), "v2");
        register(registered, MetricId.BUDGET_QUARTER_PLANNED, MetricPlan.BUDGET_QUARTER_PLANNED, "BUDGET_VIEW",
                MetricDimension.QUARTER, Set.of(MetricDimension.QUARTER), Set.of(MetricFilterField.PRIMARY_CATEGORY),
                "active budget_project 的季度计划字段按 Q1 至 Q4 分别合计，并按请求 limit 依次截断", List.of("budget_project"));
        register(registered, MetricId.CONTRACT_TOTAL, MetricPlan.CONTRACT_TOTAL, "CONTRACT_VIEW",
                MetricDimension.NONE, Set.of(MetricDimension.NONE), Set.of(MetricFilterField.CONTRACT_STATUS),
                "active contract.total_amount_cents 的合计", List.of("contract"));
        register(registered, MetricId.CONTRACT_PAYABLE, MetricPlan.CONTRACT_PAYABLE, "CONTRACT_VIEW",
                MetricDimension.NONE, Set.of(MetricDimension.NONE), Set.of(MetricFilterField.CONTRACT_STATUS),
                "有效合同下有效支付条款应付金额的合计，不回退读取合同根历史金额",
                List.of("contract", "contract_execution_line"), "v2");
        register(registered, MetricId.CONTRACT_ACCRUAL, MetricPlan.CONTRACT_ACCRUAL, "CONTRACT_VIEW",
                MetricDimension.NONE, Set.of(MetricDimension.NONE), Set.of(MetricFilterField.CONTRACT_STATUS),
                "有效合同下有效支付条款计提金额的合计，不回退读取合同根历史金额",
                List.of("contract", "contract_execution_line"), "v2");
        register(registered, MetricId.CONTRACT_PAID, MetricPlan.CONTRACT_PAID, "CONTRACT_VIEW",
                MetricDimension.NONE, Set.of(MetricDimension.NONE, MetricDimension.MONTH),
                Set.of(MetricFilterField.CONTRACT_STATUS, MetricFilterField.PAYMENT_MONTH),
                "仅 active、PAID 的 contract_execution_line.payment_amount_cents；不从预算分摊重复计算", List.of("contract", "contract_execution_line"));
        register(registered, MetricId.BUDGET_PROJECT_PAID, MetricPlan.BUDGET_PROJECT_PAID, "BUDGET_VIEW",
                MetricDimension.NONE, Set.of(MetricDimension.NONE), Set.of(MetricFilterField.PRIMARY_CATEGORY),
                "有效支付分摊合计；同时解析新版预算合同明细与历史月度目标，每条分摊只计一次",
                List.of("contract_payment_allocation", "budget_contract_detail", "budget_monthly_detail", "budget_project"), "v2");
        register(registered, MetricId.CONTRACT_EXPOSURE, MetricPlan.CONTRACT_EXPOSURE, "CONTRACT_VIEW",
                MetricDimension.NONE, Set.of(MetricDimension.NONE), Set.of(MetricFilterField.CONTRACT_STATUS),
                "每份有效合同的条款应付合计减去截至日权威实付合计，单份合同最低为零后求和",
                List.of("contract", "contract_execution_line"), "v2");
        register(registered, MetricId.INCIDENT_ESTIMATED_IMPACT, MetricPlan.INCIDENT_ESTIMATED_IMPACT, "INCIDENT_VIEW",
                MetricDimension.NONE, Set.of(MetricDimension.NONE), Set.of(),
                "active business_incident.estimated_impact_cents 的合计，空值按零", List.of("business_incident"));
        definitions = Map.copyOf(registered);
    }

    public MetricDefinition require(String metricId) {
        if (metricId == null || metricId.isBlank()) throw notRegistered();
        try {
            MetricDefinition definition = definitions.get(MetricId.valueOf(metricId));
            if (definition == null) throw notRegistered();
            return definition;
        } catch (IllegalArgumentException exception) {
            throw notRegistered();
        }
    }

    public List<MetricDefinition> all() {
        return Arrays.stream(MetricId.values()).map(definitions::get).toList();
    }

    private void register(
            Map<MetricId, MetricDefinition> target,
            MetricId id,
            MetricPlan plan,
            String permission,
            MetricDimension defaultDimension,
            Set<MetricDimension> dimensions,
            Set<MetricFilterField> filters,
            String calculation,
            List<String> sources) {
        register(target, id, plan, permission, defaultDimension, dimensions, filters, calculation, sources, "v1");
    }

    private void register(
            Map<MetricId, MetricDefinition> target,
            MetricId id,
            MetricPlan plan,
            String permission,
            MetricDimension defaultDimension,
            Set<MetricDimension> dimensions,
            Set<MetricFilterField> filters,
            String calculation,
            List<String> sources,
            String version) {
        target.put(id, new MetricDefinition(id, plan, permission, defaultDimension, dimensions, filters,
                "CNY_CENTS", calculation, sources, version));
    }

    private static BusinessException notRegistered() {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "METRIC_NOT_REGISTERED");
    }
}

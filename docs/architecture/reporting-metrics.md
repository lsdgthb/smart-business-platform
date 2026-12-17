# 经营概览与指标查询

## 目标和边界

经营概览是只读、受权限约束的应用服务，不是通用 BI、数据库查询接口或 SQL 代理。它只发布 `MetricRegistry` 显式登记的指标；调用方只能指定指标 ID、已登记维度、已登记筛选值以及 1–100 的行数上限。

* 不接受 SQL、表名、列名、表达式、函数、排序、操作符扩展或客户端数据范围。仅 `BUDGET_QUARTER_PLANNED` 明细接受服务端签名的不透明 `cursor`；该游标绑定年度、用户、`DataScope`、指标、维度、筛选条件和 `limit`。聚合查询及其他指标的明细仍拒绝 `cursor`。
* `DataScopeContext` 只来自已认证 `IamPrincipal`。请求体没有部门、业务组、所有者或用户范围，不能扩大可见范围。
* 查询编译器仅从枚举拥有的固定计划生成 SQL；筛选和值域均通过 `NamedParameterJdbcTemplate` 命名参数绑定。
* `ALL` 可见全部；否则记录匹配任一服务端授予的部门、业务组或所有者 ID 时可见；无范围为拒绝全部。
* 单项查询和明细回查先检查该指标的源域查看权限。概览只包含主体实际拥有源域查看权限的指标，避免以空结果泄露未授权来源。

| 接口 | 认证与权限 | 用途 |
| --- | --- | --- |
| `GET /api/v1/reporting/overview` | Session；按每项来源权限过滤 | 返回 KPI 与概览所需月度/分类序列。 |
| `POST /api/v1/reporting/query` | Session + CSRF；该指标的源域查看权限 | 执行一项已登记指标的受限聚合。 |
| `POST /api/v1/reporting/details/query` | Session + CSRF；该指标的源域查看权限 | 用同一注册定义、截止时间、筛选和实际范围回查最多 100 条权威来源明细。 |

错误沿用 RFC 9457 响应。未登记指标返回 `METRIC_NOT_REGISTERED`；不允许的维度、筛选、操作符、限额或年度返回稳定的 `METRIC_*_NOT_ALLOWED` 错误码。

## 时间、金额和解释

`asOf` 是服务端 `BusinessClock` 的 `Instant`。所有涉日期支付计算以 `Asia/Shanghai` 业务日作为不晚于截止日的上限。`scope` 是实际执行范围摘要（带排序后的范围 ID），`appliedQuery` 是服务端验证后的有限 DSL；均不能用作后续请求的授权凭据。

金额内部使用非负 `MoneyCents`/`long`；API 的 `amountCents` 为规范十进制整数字符串，单位固定为 `CNY_CENTS`。浏览器保留字符串，并用 `bigint` 累计、缩放和显示；绝不把金额或乐观锁版本变为 JavaScript `number`。

每个指标响应都包含 `unit`、`calculation`、`sources`、`definitionVersion`、`asOf`、`scope`、`appliedQuery` 和结果行。定义版本当前为 `v1`；口径或来源变化必须提升版本并同步更新注册表、OpenAPI、测试和本文档。

## 指标注册表

| 指标 ID | 权限 | 允许维度/筛选 | 权威来源和口径 |
| --- | --- | --- | --- |
| `BUDGET_ANNUAL_EXPECTED` | `BUDGET_VIEW` | `NONE`、`PRIMARY_CATEGORY`；`PRIMARY_CATEGORY` | active、范围内 `budget_project.annual_expected_expenditure_cents` 合计；概览按主分类展示。 |
| `BUDGET_QUARTER_PLANNED` | `BUDGET_VIEW` | 仅 `QUARTER`；`PRIMARY_CATEGORY` | active、范围内预算项目 Q1–Q4 计划字段分别合计。 |
| `CONTRACT_TOTAL` | `CONTRACT_VIEW` | `NONE`；`CONTRACT_STATUS` | active、范围内 `contract.total_amount_cents` 合计。 |
| `CONTRACT_PAYABLE` | `CONTRACT_VIEW` | `NONE`；`CONTRACT_STATUS` | active、范围内 `contract.payable_amount_cents` 合计。 |
| `CONTRACT_ACCRUAL` | `CONTRACT_VIEW` | `NONE`；`CONTRACT_STATUS` | active、范围内 `contract.current_year_accrual_cents` 合计。 |
| `CONTRACT_PAID` | `CONTRACT_VIEW` | `NONE`、`MONTH`；`CONTRACT_STATUS` | 只统计关联 active、范围内合同上的 active、`PAID` 履约行 `contract_execution_line.payment_amount_cents`，且付款日不晚于截止业务日；概览按月展示。 |
| `BUDGET_PROJECT_PAID` | `BUDGET_VIEW` | `NONE`；`PRIMARY_CATEGORY` | 只统计 active `contract_payment_allocation.allocation_amount_cents`，连接 active 月度明细和预算项目。 |
| `CONTRACT_EXPOSURE` | `CONTRACT_VIEW` | `NONE`；`CONTRACT_STATUS` | 每份 active、范围内合同的 `max(应付 − 截止日前 active PAID 履约行支付额, 0)` 再合计。 |
| `INCIDENT_ESTIMATED_IMPACT` | `INCIDENT_VIEW` | `NONE`；无 | active、范围内 `business_incident.estimated_impact_cents` 合计，空值按零。 |

### 防止重复计算

合同实际支付与预算项目实际支付是两个不同事实：`CONTRACT_PAID` 仅读取履约行支付金额，绝不从支付分摊表回推；`BUDGET_PROJECT_PAID` 仅读取支付分摊金额，绝不以履约行金额替代。实体关联或权限筛选不能替代各指标登记的权威事实来源。

## 前端可访问性

概览卡片展示 KPI 的单位、口径、来源、截至时间和实际权限范围，并提供受保护的明细入口。月度支付为单序列折线图，预算分类为单度量条形图。图表以 `bigint` 比例计算金额，提供悬停和键盘焦点 tooltip、可聚焦文本摘要和可见等价 HTML 表格；单度量采用一个蓝色系列色，避免彩虹色误导。

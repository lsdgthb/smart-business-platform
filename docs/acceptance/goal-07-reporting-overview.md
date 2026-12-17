# Goal 07 经营概览阶段验收记录

## 当前结果

经营概览已改为中文领导视图。页面以所选年度为中心展示前两年、当年和后两年共五年；卡片展示当年金额、中文数据状态和较上年变化，不再显示指标编码、`CNY_CENTS`、表名、计算表达式、DataScope 编码或技术时间戳。

V21 和 PRD V1.0 没有绘制经营概览页面，因此本 Goal 没有伪造同尺寸原型对照；页面沿用现有平台导航、颜色、间距和中文业务语义。预算与合同口径仍以 V21、PRD 和 Goal 07 设计文档为准。

## 本阶段修改文件

- 后端指标与下钻：`backend/src/main/java/com/smartbusiness/platform/reporting/**`
- 后端测试：`backend/src/test/java/com/smartbusiness/platform/reporting/**`
- API 契约：`api/openapi.yaml`
- 生成客户端：`frontend/src/api/generated/**`
- 概览页面：`frontend/src/features/overview/OverviewPage.vue`
- 中文 ViewModel：`frontend/src/features/overview/overviewViewModel.ts`
- 查询适配：`frontend/src/features/overview/overviewApi.ts`
- 明细抽屉：`frontend/src/features/overview/MetricDetailDrawer.vue`
- 图表：`frontend/src/features/overview/charts/MonthlyPaidLineChart.vue`、`CategoryAmountBarChart.vue`、`QuarterPlanChart.vue`
- 前端单测：`frontend/src/features/overview/OverviewPage.spec.ts`、`MetricDetailDrawer.spec.ts`
- 页面验收：`frontend/tests/e2e/goal-07-reporting-overview.spec.ts`
- 范围与状态验收：`frontend/tests/e2e/goal-07-reporting-acceptance.spec.ts`
- UTF-8 夹具保护：`docs/acceptance/goal-04-budget-fixtures.sql`、`frontend/tests/e2e/fixtures.test.mjs`

## 实际验证

- 后端聚焦测试：`MetricQueryIT` 9/9、`MetricSqlCompilerTest` 8/8、`MetricQueryServiceTest` 1/1，共 18/18。最新一次 `MetricQueryIT` 使用无宿主端口的全新 `goal07_reporting_8` schema 从 V1 迁移到 V14 后执行，并显式断言有限经理的下钻响应不含“隐藏合同”。
- 前端单测：26 个文件、120/120；经营概览覆盖六种中文数据状态。
- `pnpm typecheck`：通过。
- `pnpm lint`：通过，0 warning。
- `pnpm build`：通过；保留现有单包大于 500 kB 的 Vite 提示。
- OpenAPI 客户端：连续生成两次 SHA-256 一致；生成类型包含 `asOf`、`PAYMENT_MONTH`、`selectedTotalCents`、`dataState`、`isEstimated`、通用 cursor 和五年序列。
- 隔离页面验收：1/1。通过正常登录入口验证 2024–2028 五年对比、三类图表、预算分类下钻、支付月份下钻及中文明细抽屉。
- 范围与失败态页面验收：4/4。公司范围合同总额为 1,000 元且下钻含可见合同 100 元和隐藏合同 900 元；有限经理仅见 100 元可见合同，响应与页面均不含范围外名称。单指标失败时只有“异常预计影响”显示“暂时无法读取”，整页失败只显示中文业务提示。
- 空库与真实零页面验收：各 1/1。独立 `goal07_acceptance_states` schema 的业务表为零行时全部指标显示“暂无业务数据”；写入一条金额为 0 的异常后，该指标显示“0 元／本年为零”，其余空来源仍显示“暂无业务数据”。
- 乱码复核：5002 隔离库中 3 个 Goal 04 合同名称、2 个预算项目名称和 1 条执行备注均以正确 UTF-8 十六进制回读；修复只命中固定 ID 和 `created_by='GOAL04_TEST'` 的测试记录。

## 截图

- `output/playwright/goal-07/overview-1440x900.png`
- `output/playwright/goal-07/overview-1024x768.png`
- `output/playwright/goal-07/overview-768x900.png`
- `output/playwright/goal-07/overview-320x720.png`
- `output/playwright/goal-07/overview-company-scope.png`
- `output/playwright/goal-07/overview-manager-scope.png`
- `output/playwright/goal-07/overview-real-zero.png`
- `output/playwright/goal-07/overview-empty-database.png`
- `output/playwright/goal-07/overview-partial-failure.png`
- `output/playwright/goal-07/overview-page-failure.png`

隔离预览保留在 `http://localhost:5003/overview`，后端和 MySQL 均未暴露宿主端口。`http://localhost:5002` 未停止、未重建、未替换。

## 未解决事项

- 未运行完整 Maven 套件；本阶段只重跑 Goal 07 的 18 项聚焦测试。
- 生产构建仍有既存的大包体积提示，不影响本次页面正确性。
- “核销金额超过本行支付金额”的财务规则继续单列待确认，本 Goal 未改写该规则。

## 后续可依赖接口与组件

- `GET /api/v1/reporting/overview?year={year}`：返回 `comparisonYears`、各指标 `yearSeries`、所选年度 `rows`、`dataState` 和统一 `asOf`。
- `POST /api/v1/reporting/details/query`：支持继承 `asOf`、签名 cursor、`PRIMARY_CATEGORY` 和 `PAYMENT_MONTH` 筛选；返回 `selectedTotalCents`、`dataState`、`isEstimated`、`hasNext` 和 `nextCursor`。
- `MetricDetailDrawer.vue`：供卡片、分类柱和支付月份复用，支持通用续页、中文状态和关闭后焦点返回。
- `overviewViewModel.ts`：提供指标、状态、分类、季度和同比的穷尽中文转换。

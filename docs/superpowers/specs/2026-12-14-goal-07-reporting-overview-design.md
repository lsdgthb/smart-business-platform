# Goal 07 领导经营总览、指标解释与明细下钻设计

## 目标

领导和有限范围经理在一个只读页面中查看以所选年度为中心的五年经营指标对比，并能对所选年度从卡片、一级分类或实际支付月份回查到同一批权威业务记录。页面只呈现中文业务语言；指标编码、数据库表名、分值单位编码、DataScope 技术枚举、计算表达式和接口时间戳不得直接显示。

V21 与 PRD V1.0 没有绘制经营总览屏幕，因此本 Goal 不伪造“同尺寸原型对照”。视觉基线采用现有平台导航、间距、颜色和交接说明中的领导看数要求；预算与合同业务口径仍以 V21/PRD 为准。

## 已确认假设

1. 保留同源 Session、CSRF、服务端 Permission 和 DataScope；请求体永远不接受客户端范围。
2. 保留现有三个 `/api/v1/reporting` 接口，以新增字段和新增允许筛选扩展，不另建平行版本。
3. 不增加第三方图表依赖；使用现有 Vue/SVG/HTML 表格实现单序列图表与等价数据表。
4. 金额继续以分整数字符串传输并用 `bigint` 格式化；版本和游标保持字符串。
5. “核销金额超过本行支付金额”仍是预算规则待确认项，不影响本 Goal 的只读指标实施。
6. 用户已同意按推荐方案继续，因此本文的接口、状态与分页决策视为已批准。
7. 经营总览不是技术元数据页：单位编码、口径表达式、来源表、截止时间戳和权限范围不在卡片上展示。这些元数据仍保留在服务端契约与审计中。
8. 以当前选中年度为中心返回前两年、当年、后两年共五个年度。没有数据的年度显示准确业务空态，不删除、不移位、不用零伪装。

## 指标权威口径

| 指标 | 中文名称 | 权威口径 | 定义版本 |
| --- | --- | --- | --- |
| `BUDGET_ANNUAL_EXPECTED` | 年度预计支出 | `DETAIL` 项目直接汇总有效预算合同明细支付金额；`LEGACY` 项目读取保留的有效年度预计。每个项目只计一次。 | v2 |
| `BUDGET_QUARTER_PLANNED` | 季度计划 | 有效预算项目 Q1–Q4 计划字段；季度行不拆分页。 | v1 |
| `CONTRACT_TOTAL` | 合同总额 | 有效合同主记录总价。 | v1 |
| `CONTRACT_PAYABLE` | 合同应付 | 有效合同下有效支付条款的应付金额；不读取合同根记录的旧应付。 | v2 |
| `CONTRACT_ACCRUAL` | 合同计提 | 有效合同下有效支付条款的计提金额；不读取合同根记录的旧计提。 | v2 |
| `CONTRACT_PAID` | 合同实际支付 | 有效合同下状态为已支付的权威付款，按实际支付日期且不晚于请求截至时间。 | v1 |
| `BUDGET_PROJECT_PAID` | 项目已分摊 | 有效支付分摊；同时解析 `CONTRACT_DETAIL` 与 `LEGACY_MONTHLY` 两种目标，再按目标预算项目执行 DataScope。不得用合同实付替代。 | v2 |
| `CONTRACT_EXPOSURE` | 待付款金额 | 条款应付合计减截至日权威实付合计，单合同最低为零。 | v2 |
| `INCIDENT_ESTIMATED_IMPACT` | 异常预计影响 | 有效异常记录中已经填写的预计影响金额。 | v1 |

`CONTRACT_PAID` 与 `BUDGET_PROJECT_PAID` 是不同事实，绝不相加或互相回推。月度实际支付的月份只来自权威付款实际支付日期。

## 数据状态契约

每个指标返回 `dataState`：

- `READY`：范围内存在已估算事实，合计非零。
- `ZERO`：范围内存在至少一条已估算事实，精确合计为零。
- `NOT_ESTIMATED`：范围内存在业务记录，但对应金额均未填写。
- `NO_RECORDS_IN_SCOPE`：业务域存在数据，但所选年度与实际权限范围内没有记录。
- `EMPTY_DATABASE`：该指标的业务根表在所有年度均没有记录。
- `REQUEST_FAILED`：概览中该指标查询发生数据库访问失败；其他指标仍返回。单指标查询和明细查询继续返回标准问题响应，不吞掉错误。

`NONE` 聚合在 `EMPTY_DATABASE`、`NO_RECORDS_IN_SCOPE`、`NOT_ESTIMATED` 时返回空 rows；`ZERO` 返回精确 `0`。前端不得通过“金额是否为 0”猜状态。

## 下钻与分页契约

1. 卡片下钻继承指标、年度和概览 `asOf`。
2. 一级分类柱下钻增加 `PRIMARY_CATEGORY EQ <code>`；月度支付点下钻增加 `PAYMENT_MONTH EQ YYYY-MM`；季度计划下钻保留 `QUARTER` 维度。
3. 所有非季度明细使用按 `subjectLabel + id` 排序的服务端签名 keyset cursor；请求 `limit + 1` 判断下一页。季度明细继续以完整项目为分页单位，不拆 Q1–Q4。
4. 游标签名绑定用户、DataScope、指标、年度、维度、筛选、limit 和 `asOf`；跨用户、跨范围、跨筛选或篡改游标均拒绝。
5. 明细响应返回 `selectedTotalCents`、`dataState`、`hasNext`、`nextCursor`。页面逐页追加，任何页都不能重复或漏行；所选值可与卡片/图表值复算。
6. 明细行增加业务定位信息和 `isEstimated`，未估算金额不伪装成真实零；原有字段继续保留以兼容客户端。

## 中文 ViewModel

前端以穷尽映射将指标 ID、数据状态、一级分类和季度转换为中文。界面显示：

- 中文指标名称、所选年度金额（元）、较上年变化和五年趋势；
- `READY/ZERO/NOT_ESTIMATED/NO_RECORDS_IN_SCOPE/EMPTY_DATABASE/REQUEST_FAILED` 各自不同的中文状态；
- 月度实际支付单轴折线、一级分类预算条形、季度计划图及每张图的等价 HTML 表格；
- 中文抽屉标题、当前筛选、来源记录、期间、金额和分页按钮。

卡片不展示“单位”、“口径”、“来源”、“截至”或“实际权限范围”栏。技术字段仅用于请求、审计和键值，不作为可见文案。失败提示不得回显后端错误码、SQL、表名或字段名。

## 多年比较契约

1. `GET /api/v1/reporting/overview?year=2026` 保留现有入口，响应增加 `comparisonYears` 和每个指标的 `yearSeries`；默认为 2024–2028，最多五年。
2. `yearSeries` 每点返回年度、精确金额字符串与独立 `dataState`。某年查询失败只影响该指标该年的点，不把其他年份改写为零。
3. 现有 `rows` 仍表示所选年度的分类、月份或季度构成，卡片、分类柱和支付月份的下钻仍锁定所选年度。
4. 页面以所选年度金额为主值，用五年迷你趋势和中文同比提示补充对比；不在同一张图上堆叠九个不同量级的指标。

## 技术栈与目录

- 后端：Java 21、Spring Boot、NamedParameterJdbcTemplate、MySQL 8.4。
- 契约：`api/openapi.yaml`，客户端由 `pnpm generate-api` 生成。
- 前端：Vue 3、TypeScript、Vitest、原生 SVG/HTML。
- 后端实现：`backend/src/main/java/com/smartbusiness/platform/reporting/**`。
- 后端测试：`backend/src/test/java/com/smartbusiness/platform/reporting/**`。
- 前端实现与测试：`frontend/src/features/overview/**`。
- 验收：`docs/acceptance/goal-07-reporting-overview.md`、`output/playwright/goal-07/`。

## 命令

- 后端聚焦测试：`mvn -Dtest=MetricQueryIT,MetricSqlCompilerTest test`
- 前端单测：`pnpm test`
- 类型检查：`pnpm typecheck`
- 代码检查：`pnpm lint`
- 生产构建：`pnpm build`
- 客户端生成：`pnpm generate-api`

后端写入夹具、迁移和并发验证只能使用无宿主端口的隔离 MySQL；不得操作 `localhost:5002` 开发栈。

## 测试缝隙

1. reporting HTTP API：金额来源、状态、范围、筛选、截至时间、分页和游标签名。
2. `MetricQueryService.overview`：单指标数据库失败只形成局部失败结果。
3. OpenAPI 与生成客户端：新增字段、筛选和游标均有精确类型。
4. Overview 页面：中文 ViewModel、六种数据状态、精确金额、三类图表和响应式布局。
5. 明细抽屉：继承筛选/截至时间、逐页追加、复算、键盘和焦点。

每个实现切片遵循红灯→最小实现→绿灯；预期值使用本规格的固定金额，不在测试中复制生产计算。

## 边界

- 始终：服务端执行 Permission/DataScope；金额精确；查询参数绑定；公开接口同步 OpenAPI 和客户端；保留审计与历史兼容。
- 需业务裁定后才做：核销超本行支付规则、增加未确认指标、改变合同或预算写入事实。
- 禁止：客户端范围、任意 SQL/列名、把根合同旧应付/计提当新口径、只统计一种分摊目标、把请求失败显示为零、暴露技术编码、停止或重建 5002。

## 完成标准

1. 同一隔离数据集中，年度预计、条款应付、条款计提、权威实付和双目标项目已分摊均可按规格复算。
2. 公司范围与经理范围返回不同但可解释的结果；范围外明细不泄露名称。
3. 五年比较中的空库、范围内无记录、真实零、尚未估算、整页失败和单指标单年失败均有独立测试与中文页面证据。
4. 卡片、分类柱和支付月份各完成一次下钻；请求继承年度、筛选、范围和截至时间，跨页无重复遗漏。
5. 月度折线、分类条形、季度计划和等价表格均可键盘访问，320/768/1024/1440 宽度可用。
6. 后端聚焦测试、OpenAPI 生成、前端单测、类型检查、lint 和生产构建通过；隔离页面截图与金额对账文档齐全。

## 未决事项

没有阻塞 Goal 07 的未决事项。“核销金额超过本行支付金额”继续单列等待业务确认，不在本 Goal 改动。

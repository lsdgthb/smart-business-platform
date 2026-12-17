# Goal 10 独立终验与偏差修复报告

终验日期：2026-12-15。

产品基线为 `doc/数据录入原型.html`（V21）、`doc/数据录入系统.docx`（PRD V1.0）和 `doc/前端原型实现偏差复盘与交接说明.md`。本轮新增真正空业务库环境 `http://127.0.0.1:5008`（Compose 项目 `sbp-goal10-blank`），只映射前端；另以 `sbp-goal10-full-c` 的全新网络和全新卷执行完整 E2E，前端、后端和 MySQL 均未映射宿主端口。此前 `http://127.0.0.1:5006` 的终验资料继续保留。5002 开发栈未停止、重建或写入，未访问 `D:\yingxuan-work\`。

## 签收结论

Goal 01–09 的经理完整链路、领导回查、权限、并发、授权到期、V21 同尺寸对照和失败状态均已在隔离环境复验。终验中可复现的经营概览 SQL 年度口径、异常列表中文业务文案、表格日期筛选英文残留、合同 V2 导入可编辑单元格计数和隔离账号权限断言偏差已经修复并回归。

经营概览现为全中文业务视图，展示所选年度前后各两年的五年对比，不显示指标编码、来源表、访问范围或技术口径。金额均以元显示千分位和两位小数。

除“核销金额超过本行支付金额”的业务规则仍按既定要求单列待确认外，Goal 04–10 的当前实现和终验证据满足签收条件。该待确认项未被本次终验自行裁定，也未放宽现有保护。

## Goal 04–10 完成审计

| Goal | 当前证据 | 审计结论 |
| --- | --- | --- |
| 04 年度预算合同明细 | V13 差量迁移、新旧模型显式转换、历史金额留痕、跨年受权候选与合同停用保护；完整后端验证迁移至 V15。 | 完成；核销超本行支付仍单列待确认。 |
| 05 年度预算整表 | V21 同尺寸对照、空树建项目、跨年关联合同、二维粘贴、只读公式保护、保存回读和双会话冲突；本轮修正宽表定位用例后纳入全套 E2E。 | 完成。 |
| 06 真实支付分摊 | 合同端和预算端共用分摊事实，部分分摊、更正、余额、权限和幂等回查均有页面及集成测试证据。 | 完成。 |
| 07 经营总览 | 指标采用新版预算、条款、权威付款及分摊口径；经营概览已全中文，展示所选年度前后各两年，不显示指标编码、来源表或访问范围。 | 完成。 |
| 08 经营异常 | 人工异常登记到解决、领导只读详情、自动预警与回源、分页总数及权限隔离均已验证。 | 完成。 |
| 09 导入导出 | V3 合同／预算往返、中文阅读整表、V2 万元兼容、预检零入库、幂等确认及受限导出均有隔离证据。 | 完成。 |
| 10 独立终验 | 真空业务库经理到领导全页面链路、V21 对照、金额对账、权限／并发／授权到期、失败状态及全新 Compose 全套回归。 | 完成。 |

## 一、V21 原型与实现同尺寸对照

预算和合同原型、实现均使用 1440×900 视口截图。

| 页面 | V21 原型 | 实现 | 核验结果 |
| --- | --- | --- | --- |
| 年度预算 | [原型](../../output/playwright/goal-10/prototype-budget-v21-1440x900.png) | [实现](../../output/playwright/goal-10/implementation-budget-2029-1440x900.png) | 费用类在前、资本类在后；分类与项目纵向合并；合同明细逐行；金额单位为元；没有月份、独立人工合计或本年计提列。 |
| 合同履约 | [原型](../../output/playwright/goal-10/prototype-contract-v21-1440x900.png) | [实现](../../output/playwright/goal-10/implementation-contract-1440x900.png) | 合同根纵向合并，三条支付约定逐行展示，应付金额属于条款而非合同根。 |

交互补充证据：

- [640×900 窄屏预算](../../output/playwright/goal-10/budget-narrow-640x900.png)
- [列筛选](../../output/playwright/goal-10/budget-column-filter-1440x900.png)
- [日期范围筛选全中文](../../output/playwright/goal-10/budget-date-range-filter-chinese-1440x900.png)
- [金额排序](../../output/playwright/goal-10/budget-amount-sort-1440x900.png)

后三张交互截图的实际像素为 1249×1277，文件名沿用浏览器会话早期命名；同尺寸原型对照的四张截图实际像素均为 1440×900。

## 二、经理与领导任务结果

### 经理链路

经理通过正常页面完成：

1. 新建 2028 年跨年合同 `G10-CROSS-2028`，保存三条支付约定并刷新回读。
2. 在 2029 年预算中新增“Goal10 数智平台升级项目”，关联上述 2028 年合同，保存支付金额、核销金额、日期和执行备注。
3. 登记权威实付 `1,000.00` 元，分摊 `600.00` 元到该预算明细；合同端和预算端均回读已分摊 `600.00`、待分摊 `400.00`，合同实付未被分摊改写。
4. 登记“Goal10 跨年预算支付异常”，补充措施、跟进、处理结果和解决日期，刷新后状态为“已解决”。

证据：

- [合同保存刷新](../../output/playwright/goal-10/contract-created-refresh-1440x900.png)
- [预算保存刷新](../../output/playwright/goal-10/budget-saved-refresh-1440x900.png)
- [合同端分摊](../../output/playwright/goal-10/allocation-contract-side-1440x900.png)
- [预算端分摊](../../output/playwright/goal-10/allocation-budget-side-1440x900.png)
- [异常解决详情](../../output/playwright/goal-10/manager-resolved-incident-1440x900.png)

### 真正空业务库补充链路

在 `sbp-goal10-blank` 中不加载 E2E 业务夹具，仅保留固定字典依赖的 2026 年度。经理通过正常页面创建 2025 年度、2025 合同与条款、2026 预算项目，跨年关联后填写支付 `1,000.00` 元、核销 `50.00` 元并分摊 `600.00` 元；随后登记并解决异常。领导从卡片、分类条和 2026-05 支付月份回查同一批记录。页面脚本结果为 1/1 通过，数据库只读对账得到年度预计 `1,000.00`、纳入当年预算 `950.00`、已分摊 `600.00`、待分摊 `400.00`。

证据：[经理年度](../../output/playwright/goal-10-blank/00-manager-years.png) · [合同实付](../../output/playwright/goal-10-blank/01-manager-contract-paid.png) · [跨年预算](../../output/playwright/goal-10-blank/02-manager-budget-cross-year.png) · [预算端分摊](../../output/playwright/goal-10-blank/03-budget-allocation-target.png) · [合同端回查](../../output/playwright/goal-10-blank/04-contract-allocation-source.png) · [异常解决](../../output/playwright/goal-10-blank/05-manager-incident-resolved.png) · [领导五年概览](../../output/playwright/goal-10-blank/06-leader-overview-five-year.png) · [领导异常详情](../../output/playwright/goal-10-blank/07-leader-incident-read-only.png)

### 领导链路

- 2026 年概览显示 2024–2028 五年对比。年度预计 `232,000.00` 元、实际支付 `1,000.00` 元、异常预计影响 `6.00` 元；卡片、预算分类条和 2026-06 支付月份均可下钻并复算。
- 对经理本次新增记录做同记录回查：2029 年年度预计 `1,000.00` 元、项目已分摊 `600.00` 元、异常预计影响 `100.00` 元；预算卡片和“4-系统建设”分类条均回到“Goal10 数智平台升级项目”。切到 2028 年后，合同总额 `6,000.00` 元可下钻到 `G10-CROSS-2028 Goal10 跨年验收合同`。
- 该合同的权威付款日期为 2029-01-15，晚于本次验收截至时间 2026-12-15，因此服务端按截至时间保护将其显示为“尚未估算”，没有把未来付款提前计入实际支付。支付月份下钻使用当前截至时间内的 2026-06 权威付款记录验证。
- 概览请求失败时显示“经营概览暂时无法读取，请稍后重试”，不会伪装成金额为零或无记录。

证据：

- [全中文五年概览](../../output/playwright/goal-10/leader-overview-chinese-multiyear-1440x900.png)
- [2029 同记录概览](../../output/playwright/goal-10/leader-overview-2029-same-records-1440x900.png)
- [2029 预算卡片同记录下钻](../../output/playwright/goal-10/leader-2029-card-drilldown-1440x900.png)
- [2029 分类条同记录下钻](../../output/playwright/goal-10/leader-2029-category-drilldown-1440x900.png)
- [2028 合同同记录下钻](../../output/playwright/goal-10/leader-2028-contract-drilldown-1440x900.png)
- [2026 实际支付卡片下钻](../../output/playwright/goal-10/leader-paid-card-drilldown-1440x900.png)
- [2026 支付月份下钻](../../output/playwright/goal-10/leader-paid-month-drilldown-1440x900.png)
- [2026 分类下钻](../../output/playwright/goal-10/leader-category-drilldown-1440x900.png)
- [概览请求失败](../../output/playwright/goal-10/leader-overview-request-failure-1440x900.png)

## 三、金额对账表

| 对账对象 | 输入或权威事实 | 页面／报表结果 | 结论 |
| --- | --- | --- | --- |
| 2029 预算合同明细 | 支付 `1,000.00`，核销 `100.00` | 年度预计 `1,000.00`，纳入当年预算 `900.00` | `1,000.00 - 100.00 = 900.00`，准确。 |
| 支付分摊 | 实付 `1,000.00`，有效分摊 `600.00` | 已分摊 `600.00`，待分摊 `400.00` | `1,000.00 - 600.00 = 400.00`；两端一致。 |
| 2028 合同 | 合同总价 `6,000.00` | 领导合同总额卡片和明细均为 `6,000.00` | 根记录与领导回查一致。 |
| 2029 异常 | 预计影响 `100.00` | 领导异常预计影响 `100.00` | 与经理解决记录一致。 |
| 2026 年度预计 | 8 条预算明细合计 | `232,000.00` | 分类条和下钻行可复算为同一金额。 |
| 2026 实际支付 | 2025 合同在 2026-06-15 权威实付 `1,000.00` | 2026 卡片、月份图和明细均为 `1,000.00` | 证明按实际支付日期归属统计年度。 |

## 四、权限、安全、并发和恢复结果

| 场景 | 结果 | 证据 |
| --- | --- | --- |
| 授权到期未确认输入 | F2 输入 `123.45` 后不按 Enter，真实授权到期立即阻止服务器写入；单元格位置和文本仍在内存。重新授权后恢复并保存，刷新仍为 `123.45`。 | [到期前](../../output/playwright/goal-10/edit-grant-pending-before-expiry-1440x900.png) · [到期保留](../../output/playwright/goal-10/edit-grant-pending-preserved-after-expiry-1440x900.png) · [续期保存回读](../../output/playwright/goal-10/edit-grant-resumed-saved-readback-1440x900.png) |
| 同一条款并发 | 两个会话分别把第二期应付改为 `2,100.00` 和 `2,200.00`；后保存方收到 409，抽屉显示具体条款、服务器金额和本地草稿金额。 | [条款冲突](../../output/playwright/goal-10/contract-second-clause-conflict-1440x900.png) |
| 有限数据范围 | 受限账号只能看到授权项目，不显示范围外预算或预警名称；正常页面导出的工作簿解包后也不含范围外名称。 | [限域页面](../../output/playwright/goal-10/restricted-budget-scope-1440x900.png) · [限域导出](../../output/playwright/goal-10/restricted-budget-export.xlsx) |
| 请求失败 | 经营概览明确显示中文失败状态，不把失败当空库、无记录或真实零。 | [失败状态](../../output/playwright/goal-10/leader-overview-request-failure-1440x900.png) |

受限账号只具备 `BUDGET_VIEW`、`CONTRACT_VIEW`、`INCIDENT_VIEW`，没有编辑入口。Session、CSRF、服务端 Permission、DataScope、EditGrant、幂等、乐观锁、审计和年度关闭保护均未绕过。

## 五、实际回归结果

- 后端完整验证：在 JDK 21 容器和 Testcontainers MySQL 8.4 下先新鲜执行完整 `verify` 的 Surefire 阶段，再用隔离双网络和专用、无宿主端口的迁移库重跑完整 Failsafe 阶段；Surefire 65 项、Failsafe 165 项，共 230 项，0 失败、0 错误、1 跳过，两个阶段最终退出码均为 0，Failsafe 为 `BUILD SUCCESS`。真实空 schema 逐个应用 V1→V15。跳过项为需要外部迁移连接的 `ContractSpreadsheetMigrationIT#v12ReconcilesLegacyContractsAndAllocatesNewSerials`。
- 前端 OpenAPI 客户端生成：通过，生成 4 个文件；生成前后全部生成文件 SHA-256 无变化，未产生客户端漂移。
- 前端 Lint：通过，0 warning。
- 前端类型检查：通过。
- 前端单测：29 个测试文件、130/130 通过。
- 前端生产构建：142 个模块，构建成功；只有大 chunk 警告。
- 全新 Compose E2E：`sbp-goal10-full-c` 使用新网络、新 MySQL 卷且无宿主端口映射；15 项通过、9 项按空库／截图／专用状态环境条件跳过，退出码 0。空库专用链路另在 `sbp-goal10-blank` 以 1/1 通过。
- 2029/2028 领导同记录页面脚本：退出码 0，断言预算、分摊、异常、合同金额和业务名称均匹配。
- 隔离环境：`sbp-goal10-blank` 的前端、后端和 MySQL 保持 healthy，`http://127.0.0.1:5008` 可供人工复查；完整 E2E 的临时项目在取得退出码后按明确资源名清理。

Docker Desktop 29.8.2 的 Testcontainers 探测需显式传 `-Dapi.version=1.44`；不传时会因 Docker 最小 API 版本返回 400。这是本机验证参数，不是业务服务对外 API。

## 主要修改文件

### Goal 10 偏差修复

- `backend/src/main/java/com/smartbusiness/platform/reporting/infrastructure/MetricSqlCompiler.java`
- `backend/src/test/java/com/smartbusiness/platform/reporting/infrastructure/MetricSqlCompilerTest.java`
- `backend/src/test/java/com/smartbusiness/platform/reporting/MetricQueryIT.java`
- `backend/src/main/java/com/smartbusiness/platform/importexport/ImportService.java`
- `backend/src/test/java/com/smartbusiness/platform/importexport/ImportEditableCellCountTest.java`
- `backend/src/test/java/com/smartbusiness/platform/e2e/E2eFixtureInitializerPersistenceTest.java`
- `frontend/src/features/incident/IncidentListPage.vue`
- `frontend/src/features/incident/IncidentListPage.spec.ts`
- `frontend/src/components/business-sheet/BusinessSheet.vue`
- `frontend/src/components/business-sheet/businessSheetLocale.ts`
- `frontend/src/components/business-sheet/businessSheetLocale.spec.ts`
- `frontend/src/features/overview/OverviewPage.vue`
- `frontend/tests/e2e/goal-05-budget-sheet.spec.ts`
- `frontend/tests/e2e/goal-07-reporting-overview.spec.ts`
- `frontend/tests/e2e/goal-10-blank-chain.spec.ts`
- `frontend/eslint.config.js`
- `frontend/output/goal10-leader-2029-evidence.mjs`

### 终验记录

- `docs/superpowers/plans/2026-12-15-goal-10-independent-acceptance.md`
- `docs/acceptance/goal-10-independent-final-acceptance.md`
- `tasks/todo.md`
- `tasks/plan.md`

## 剩余偏差与待确认项

1. **财务规则待确认**：“核销金额超过本行支付金额”继续返回既有待裁定保护，不在本次终验内决定允许、禁止或如何归属。其余工作不受影响。
2. **5002 附件乱码当前不可复现**：只读核验时，5002 数据库业务名称和页面均为正常中文，证据为 [5002 中文只读核验](../../output/playwright/goal-10/dev5002-budget-chinese-readonly-1440x900.png)。附件更像旧缓存或旧时点页面；未对历史数据做猜测性改写。
3. **构建体积提示**：Vite 报告主 JavaScript chunk 约 1.32 MB、gzip 约 384 KB，超过默认 500 KB 提示线；不影响本次功能和正确性签收，后续可按路由拆包。
4. **未来付款的截至时间语义**：2029-01-15 的付款在 2026-12-15 终验时不应提前进入“实际支付”。本次把它记录为正确的截至时间行为；到对应日期后可再做同一付款月份回查。

## 后续可依赖组件

- 领导五年中文概览及 `MetricDetailDrawer.vue` 下钻。
- 预算、合同两张 V21 整表及通用 `BusinessSheet.vue` 中文筛选、排序、剪贴板和授权恢复能力。
- 合同／预算共用 `PaymentAllocationDrawer` 双向分摊查询和更正能力。
- 经营异常列表、人工异常详情和自动预警回源。
- V3 预算／合同可回导工作簿、中文业务整表、V2 万元兼容和中文导入预检。

本次未提交、未 push、未创建 PR。5006 隔离环境保留供人工复查。

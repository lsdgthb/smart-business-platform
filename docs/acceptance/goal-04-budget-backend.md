# Goal 04 年度预算合同明细后端验收

## 交付范围

Goal 04 以新增模型与显式转换并行保留旧月度预算：V13 只扩展 `budget_project`，新增无月份的 `budget_contract_detail`，不删除或改写 `budget_monthly_detail` 与 `contract_payment_allocation`。新版写入使用独立的 `detail-batch-save`，旧 V2 写入仍保留，并禁止覆盖已转换为 `DETAIL` 的项目。

主要修改位置：

- [V13 迁移](../../backend/src/main/resources/db/migration/V13__add_budget_contract_details.sql)、[迁移对账测试](../../backend/src/test/java/com/smartbusiness/platform/budget/BudgetContractDetailMigrationIT.java)。
- [新版预算应用服务](../../backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetDetailApplicationService.java)、[公式](../../backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetDetailFormula.java)、[校验](../../backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetDetailValidationService.java)、[持久化 Mapper](../../backend/src/main/java/com/smartbusiness/platform/budget/infrastructure/BudgetMapper.java)。
- [合同引用保护](../../backend/src/main/java/com/smartbusiness/platform/contract/application/ContractApplicationService.java)、[并发测试](../../backend/src/test/java/com/smartbusiness/platform/contract/ContractReferenceConcurrencyIT.java)。
- [固定目录写保护](../../backend/src/main/java/com/smartbusiness/platform/dictionary/DictionaryAdminService.java)及其 [HTTP 集成测试](../../backend/src/test/java/com/smartbusiness/platform/dictionary/DictionaryYearIT.java)。
- [预算 V3 导入导出后端](../../backend/src/main/java/com/smartbusiness/platform/importexport)、[OpenAPI](../../api/openapi.yaml)和[生成客户端](../../frontend/src/api/generated/sdk.gen.ts)。
- [设计](../superpowers/specs/2026-12-12-goal-04-budget-contract-details-design.md)、[实施计划](../superpowers/plans/2026-12-12-goal-04-budget-backend.md)、[隔离 SQL 夹具](goal-04-budget-fixtures.sql)和[HTTP 验收脚本](goal-04-budget-api.mjs)。

## 隔离 HTTP 验收

2026-12-13 在 `smart-business-platform-e2e` 隔离 Compose 网络执行。后端和 MySQL 均没有宿主机端口；验收使用真实 Session、CSRF、EditGrant、Permission 与 DataScope，不依赖 5002 开发栈。

| 场景 | 实际结果 |
| --- | --- |
| 2026 预算引用 2025 合同 | 最终源码重建隔离 backend 后，项目 `3c8b85f7-90e1-4b81-8f6d-10266eb399eb` 保存并刷新成功，版本为字符串 `0`；两条明细 ID 为 `edfb43a6-a570-4b50-a85d-f6f2d1b9730f`、`99e61e4a-2327-49a7-9e43-1a794f969a5c`，版本均为字符串 `0`。 |
| 服务端公式 | 两条支付金额为 `25000000`、`18000000` 分，第一条核销 `500000` 分。年度预计为 `43000000` 分，两行纳入当年预算分别为 `24500000`、`18000000` 分；刷新顺序与结果一致。 |
| 权限外改绑与整批回滚 | 将可见明细改绑到权限外 2025 合同返回 403；同批项目名称修改也未落库。 |
| 不可见旧关联差量保存 | 未改变合同年度、合同 ID 的既有关联允许更新预算侧字段；响应继续返回 `LINKED_BUT_UNAVAILABLE`，合同编号和名称均为 `null`。 |
| 显式旧模型转换 | 项目 `d4000000-0000-4000-8000-000000000001` 从 `LEGACY` 转为 `DETAIL` 后，有效年度预计为 `990000` 分；历史年度预计 `12345678` 分、项目级核销 `234567` 分及旧月度明细 `e4000000-0000-4000-8000-000000000001` 均保留。审计 before/after 分别记录旧年度预计、旧项目核销和转换后的快照。 |
| 跨年合同停用保护 | 停用已被新版预算引用的 2025 合同返回 409 `CONTRACT_REFERENCED`，刷新仍为启用。并发集成测试还验证引用创建与停用二选一，数据库不会出现“有效预算引用停用合同”。 |
| 待裁定核销规则 | 本行支付 `6000` 分、核销 `8000` 分返回 422 `BUDGET_WRITE_OFF_RULE_PENDING`，没有创建项目。此结果只隔离待裁定场景，不作为最终财务规则。 |

## V12→V13 迁移对账

[迁移测试](../../backend/src/test/java/com/smartbusiness/platform/budget/BudgetContractDetailMigrationIT.java) 从空 MySQL 仅迁移到 V12，插入合法旧项目、月度明细和分摊，再升级到 V13。升级前后逐列比较的结果为：

| 旧事实 | V12 值 | V13 结果 |
| --- | ---: | --- |
| 人工年度预计 | `1234567` 分 | 根字段不变；`legacy_annual_expected_expenditure_cents=1234567` |
| 人工合计 | `7654321` 分 | 不变 |
| 项目级核销 | `89012` 分 | 根字段不变；`legacy_project_write_off_cents=89012` |
| 项目版本 | `4` | 不变，模型标记为 `LEGACY` |
| 旧月度明细 | `MONTH_01`、计划 `100000` 分、版本 `2` | 全字段一致，仍为 1 行 |
| 旧支付分摊 | `80000` 分、版本 `3` | 全字段一致，仍为 1 行 |
| 新版合同明细 | 不存在 | 不猜测生成，转换前为 0 行 |

迁移同时生成七项固定 `BUDGET_IT_CATEGORY`。服务端现在对 `BUDGET_CATEGORY` 和 `BUDGET_IT_CATEGORY` 的新增、改名和停用统一返回 422 `DICTIONARY_TYPE_READ_ONLY`；未认证、Permission 和 EditGrant 校验顺序保持不变。

## 需求到证据审计

| Goal 04 要求 | 权威证据 |
| --- | --- |
| 新版项目与无月份合同明细分别建模 | V13 迁移对账；`BudgetContractDetailMigrationIT`；OpenAPI 新写入模型没有 `monthCode`。 |
| 跨年候选和服务端受权保存 | `ContractServiceIT#budgetOnlyViewerGetsScopedActiveCrossYearOptionsWithoutSheetAccess`；`BudgetContractDetailIT#savesCrossYearMonthFreeDetailsAndReturnsExactServerFormulas` 与 `#rejectsOutOfScopeContractBeforeWritingAnyBudgetRows`；最终隔离 HTTP 回归。 |
| 年度预计和逐行纳入金额由服务端精确计算 | `BudgetDetailFormulaTest`；`BudgetContractDetailIT#savesCrossYearMonthFreeDetailsAndReturnsExactServerFormulas`；隔离回归的 `43000000`、`24500000`、`18000000` 分。 |
| 支付状态、日期、金额、核销和执行备注，资本日期及已确认项目字段 | 最终源码上的 14 项 `BudgetContractDetailIT`：资本项目字段保存回读、日期必填、支付状态仅 `PAID/ACCRUED`，以及两行财务事实刷新回读。 |
| 公式字段禁止客户端写入 | `BudgetContractDetailIT#rejectsClientOwnedFormulaFieldsWithoutWritingBudgetRows`；`McpOpenApiContractTest`；V3 导入公式列拒绝测试。 |
| 固定分类目录对所有用户只读 | `DictionaryYearIT#fixedBudgetCategoryCatalogRejectsNewItemsForAdministrators` 与 `#fixedBudgetCatalogRejectsLabelUpdatesAndDeactivationForAdministrators`，覆盖新增、改名、停用和两个固定目录。 |
| 历史月份、人工年度预计和项目级核销可追溯，不猜测拆摊 | V12→V13 迁移逐列对账；显式转换测试同时核对响应、刷新、数据库和审计 before/after；旧月度及分摊表不被转换。 |
| 不可见旧关联差量保存 | `BudgetContractDetailIT#savesBudgetSideChangesForAnUnchangedInvisibleLinkButRejectsAnInvisibleReplacement`；隔离回归确认 `LINKED_BUT_UNAVAILABLE` 且无名称泄漏。 |
| 跨年预算引用阻止合同停用及并发竞态 | `ContractReferenceConcurrencyIT#blocksDeactivationWhenAContractIsReferencedByANextYearBudgetDetail` 与并发不变量测试；隔离回归返回 `CONTRACT_REFERENCED`。 |
| 四季合计不一致继续阻断关账 | `BudgetContractDetailIT#closingUsesTheEffectiveRootAnnualForMatchingAndMismatchingLegacyAndDetailProjects`，分别覆盖新旧模型匹配和不匹配。 |
| V2 历史兼容及预算 V3 后端契约 | `ImportExportDomainIT`、`ImportExportIT`、`ImportEditableCellCountTest`；完整业务整表仍按 Goal 09 分工。 |

以上每项都至少包含数据回读、数据库不变量、错误后的零写入或迁移前后对账之一；没有用单独的 HTTP 200 或页面打开作为完成依据。

## 验证命令

- `docker run ... ./mvnw '-Dapi.version=1.44' verify`：构建成功；Surefire 55 项、Failsafe 139 项，共 194 项，0 失败、0 错误。唯一跳过项是需要外部 `CONTRACT_MIGRATION_TEST_JDBC_URL` 的 Goal 02 `ContractSpreadsheetMigrationIT`，不属于 Goal 04；Goal 04 的 V12→V13 真实迁移测试未跳过。
- 最终审计补强测试后运行 `docker run ... ./mvnw '-Dapi.version=1.44' '-Dtest=BudgetContractDetailIT' test`：14 项，0 失败、0 错误、0 跳过，构建成功。
- `corepack pnpm --dir frontend run lint`：通过，0 warning。
- `corepack pnpm --dir frontend run typecheck`：通过。
- `corepack pnpm --dir frontend run test`：19 个文件、90 项测试全部通过。
- `docker compose --env-file .env.e2e -f compose.e2e.yaml --profile e2e config --quiet`：通过；backend 与 MySQL 只声明容器端口。
- 重建仅 `smart-business-platform-e2e` 隔离 backend、重新应用夹具后，在该网络运行 `node docs/acceptance/goal-04-budget-api.mjs`：通过，输出上表的项目、明细、版本、金额与错误码。

完整 Maven 套件退出阶段会由已销毁 Testcontainers 数据库触发旧 Spring Session 清理线程的连接警告，并出现一次 fork JVM 30 秒强制退出提示；测试进程最终退出码为 0，XML 报告与 Maven 结果均为 0 失败、0 错误。该噪声不作为业务通过证据，也未隐藏任何断言失败。

Docker Desktop 29 的服务端最低 API 高于 Testcontainers 默认值，本机验证命令显式使用 JVM 属性 `-Dapi.version=1.44`。未设置该属性时集成测试会因 Docker API 400 被 `disabledWithoutDocker` 跳过，不能作为通过证据。

## Goal 05 可依赖契约

- `POST /api/v1/budget-years/{year}/projects/query`／`queryBudgetProjects`：同时返回新版 `contractDetails`、只读公式、遮蔽后的合同展示状态及旧 `legacyMonthlyDetails`。
- `POST /api/v1/budget-years/{year}/projects/detail-batch-save`／`batchSaveBudgetDetailProjects`：无月份、合同年度独立、分金额与版本均为字符串；公式字段不在写入类型中，客户端强行提交会返回 400。
- `GET /api/v1/contracts/options`／`listBudgetContractLibraryOptions`：按当前 DataScope 返回可关联合同，可使用预算年度进行跨年候选查询。
- 旧人工年度预计、人工合计、项目级核销和旧月度明细只作历史展示；Goal 05 不得把它们回写到新版公式字段。

## 未解决事项与截图分工

- `writeOffAmountCents > paymentAmountCents` 的最终财务规则仍待确认；当前只返回 `BUDGET_WRITE_OFF_RULE_PENDING` 并保证零写入，其余 Goal 05 工作可继续。
- 本项是后端契约交付，不以“页面能打开”代替验收，也不产出预算整表截图。V21 同尺寸预算整表、空树、新增项目、跨年候选、滚动冻结、核销尾列和双浏览器冲突截图由 Goal 05 提供。
- V3 后端格式、路由和 V2 兼容已建立并有领域测试；完整业务整表导出、回导、预览、错误报告与截图按 Goal 09 交付。
- 未提交、未 push、未创建 PR；5002 开发栈的服务、容器和卷未停止、重建或删除。

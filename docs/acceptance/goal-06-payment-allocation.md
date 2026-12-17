# Goal 06 真实支付分摊验收

## 交付范围

Goal 06 已把合同履约中的权威付款与预算 `DETAIL` 合同明细通过一组版本化支付分摊事实连接起来。经理可从合同付款侧或预算目标侧查看同一事实，新增、更正、停用和恢复分摊；来源余额始终汇总全部有效的新旧目标，受限账号只能看到范围内目标，但隐藏目标金额仍参与来源总额和待分摊金额计算。

本 Goal 的主要修改文件如下：

- 数据模型与决策：[`V14__add_detail_payment_allocation_targets.sql`](../../backend/src/main/resources/db/migration/V14__add_detail_payment_allocation_targets.sql)、[`0002-dual-target-payment-allocation.md`](../adr/0002-dual-target-payment-allocation.md)。
- 写入与双向查询：[`PaymentAllocationController.java`](../../backend/src/main/java/com/smartbusiness/platform/budget/api/PaymentAllocationController.java)、[`PaymentAllocationTargetQueryController.java`](../../backend/src/main/java/com/smartbusiness/platform/budget/api/PaymentAllocationTargetQueryController.java)、[`PaymentAllocationQueryController.java`](../../backend/src/main/java/com/smartbusiness/platform/contract/api/PaymentAllocationQueryController.java)、[`PaymentAllocationService.java`](../../backend/src/main/java/com/smartbusiness/platform/contract/application/PaymentAllocationService.java)、`PaymentAllocation*View/Page/Item/Command/Response`、[`ContractMapper.java`](../../backend/src/main/java/com/smartbusiness/platform/contract/infrastructure/ContractMapper.java)、[`PaymentAllocationSqlProvider.java`](../../backend/src/main/java/com/smartbusiness/platform/budget/infrastructure/PaymentAllocationSqlProvider.java)。
- API 契约与客户端：[`openapi.yaml`](../../api/openapi.yaml)及 `frontend/src/api/generated/**`。
- 共用前端抽屉：[`PaymentAllocationDrawer.vue`](../../frontend/src/features/payment-allocation/PaymentAllocationDrawer.vue)、[`usePaymentAllocationDrawer.ts`](../../frontend/src/features/payment-allocation/usePaymentAllocationDrawer.ts)、[`paymentAllocationApi.ts`](../../frontend/src/features/payment-allocation/paymentAllocationApi.ts)、[`PaymentAllocationDrawer.spec.ts`](../../frontend/src/features/payment-allocation/PaymentAllocationDrawer.spec.ts)，以及预算、合同页面和列定义中的入口。
- 回归：[`PaymentAllocationTargetMigrationIT.java`](../../backend/src/test/java/com/smartbusiness/platform/budget/PaymentAllocationTargetMigrationIT.java)、[`PaymentAllocationDetailIT.java`](../../backend/src/test/java/com/smartbusiness/platform/budget/PaymentAllocationDetailIT.java)、[`BudgetPaymentAllocationIT.java`](../../backend/src/test/java/com/smartbusiness/platform/budget/BudgetPaymentAllocationIT.java)。
- 隔离浏览器夹具：[`E2eFixtureInitializer.java`](../../backend/src/main/java/com/smartbusiness/platform/e2e/E2eFixtureInitializer.java)、[`E2eFixtureInitializerTest.java`](../../backend/src/test/java/com/smartbusiness/platform/e2e/E2eFixtureInitializerTest.java)、[`E2eFixtureInitializerPersistenceTest.java`](../../backend/src/test/java/com/smartbusiness/platform/e2e/E2eFixtureInitializerPersistenceTest.java)。夹具使用独立固定付款行、两个 `DETAIL/PAID` 目标和两个不同部门；重复播种只停用与这些固定行相连的有效分摊，保留已关闭年度及无关分摊，为每个夹具账号仅保留其专用角色和精确权限集；修复版本化夹具事实时版本只增加一次，无变化重播不增加。

## 实际业务验收

2026-12-13 在 `smart-business-platform-e2e` 隔离环境通过正常页面入口完成。E2E frontend、backend 和 MySQL 均没有宿主机端口映射；未访问或操作 `localhost:5002`。

| 场景 | 实际结果 |
| --- | --- |
| 双端正常流程 | 从 2026 合同权威付款 `1,000.00` 元依次向项目甲分摊 `600.00` 元、向项目乙分摊 `250.00` 元。刷新合同端和预算端后，已分摊 `850.00` 元、待分摊 `150.00` 元，甲收到 `600.00` 元、乙收到 `250.00` 元。 |
| 部分分摊 | 来源允许保留 `150.00` 元未分摊余额，不要求一次分完；预算目标收到金额只来自有效分摊。 |
| 更正与启停 | 甲从 `600.00` 更正为 `590.00` 后版本递增，再恢复为 `600.00`；停用时甲收到金额归零、来源余额回升，恢复后重新计入。最终主分摊为版本 `6`。 |
| 超额拒绝 | 来源只剩 `150.00` 元时提交 `200.00` 元，页面收到中文超额错误，`200.00` 草稿保留，数据库没有新增有效分摊。 |
| 未知网络结果与原键重试 | 浏览器路由先把 `10.00` 元 POST 转发到 backend，再中断浏览器响应。页面显示“结果未知”，保留金额、来源选择和重试身份；移除路由后原样重试返回先前成功结果，只有一条 `10.00` 分摊而非两条。该临时分摊随后通过页面停用。 |
| 双浏览器冲突 | 两个可编辑会话同时读到甲分摊版本 `4`。会话 A 保存 `599.00` 后，会话 B 以旧版本提交 `598.00`，收到“已被他人修改”冲突且 `598.00` 草稿仍在。随后 A 用最新版本恢复 `600.00`。 |
| 受限范围 | 受限账号预算页可见项目甲、不可见项目乙，没有编辑入口。合同来源抽屉仍显示总已分摊 `850.00`、待分摊 `150.00`，仅命名甲，并明确提示存在范围外分摊，避免用可见子集错误计算余额。 |
| 最终数据库佐证 | 权威付款为 `100000` 分、`PAID`、`2026-06-15`；两条有效分摊分别为 `60000`、`25000` 分，合计 `85000` 分，推导余额 `15000` 分。未知结果和误操作产生的 `10000`、`1000` 分记录均为停用。Flyway 当前为 V14。 |
| 角色权限佐证 | 预算和并发角色精确拥有 `BUDGET_EDIT,BUDGET_VIEW,CONTRACT_VIEW`；受限角色精确拥有 `BUDGET_VIEW,CONTRACT_VIEW`，没有 `BUDGET_EDIT`。 |

## 验证结果

- `E2eFixtureInitializerTest,E2eFixturePropertiesTest,E2eFixtureInitializerPersistenceTest`：在全新 MySQL schema 上从 V1 迁移到 V14，5 项通过，0 失败、0 错误、0 跳过。真实持久化覆盖 `CLOSED` 年度状态／版本不变、专用角色与有效权限精确集合、专用分摊窄范围停用、无关 active/inactive 分摊不变，以及夹具事实修复只增版一次。
- `PaymentAllocationDetailIT`：11 项通过，0 失败、0 错误、0 跳过，在无宿主机端口、无持久卷的 MySQL 上从 V1 迁移到 V14；`PaymentAllocationTargetMigrationIT`：1 项通过；`McpOpenApiContractTest`：4 项通过。
- 生成后的前端客户端全套复验：Vitest 26 个文件、116 项通过；`vue-tsc --noEmit`、ESLint（0 warning）和 Vite 生产构建均成功。OpenAPI 客户端连续两次生成后的 16 个文件 SHA-256 完全一致。
- 替换仅隔离 E2E backend 后的真实重播佐证：人为添加的受限账号次要 `E2E_BUDGET_ROLE` 被移除；最终仅有 `E2E_RESTRICTED_ROLE`，有效权限精确为 `BUDGET_VIEW,CONTRACT_VIEW`。backend 健康，frontend 和 MySQL 容器未替换。
- 隔离浏览器手工验收覆盖正常双端回查、部分分摊、更正、启停、超额、未知结果原键重试、两个独立浏览器的旧版本冲突和 DataScope 隐藏目标。
- 数据库只用于最终只读佐证；所有业务写入均来自正常页面/API 路径。

## 截图

- [合同端 850.00 / 150.00](../../output/playwright/goal-06/contract-side-850-150.png)
- [预算端项目甲 600.00 / 来源余额 150.00](../../output/playwright/goal-06/budget-side-alpha-600-source-balance-150.png)
- [更正为 590.00 与版本递增](../../output/playwright/goal-06/correction-alpha-590-version-1.png)
- [停用后余额回升](../../output/playwright/goal-06/deactivated-alpha-version-3.png)
- [超额拒绝且 200.00 草稿保留](../../output/playwright/goal-06/over-allocation-rejected-draft-retained.png)
- [受限账号用共同前缀搜索时仅项目甲可见、项目乙隐藏（显示 1 行）](../../output/playwright/goal-06/restricted-scope-search-alpha-only-beta-hidden.png)
- [隐藏分摊仍计入来源余额](../../output/playwright/goal-06/restricted-source-hidden-allocation-counted.png)
- [网络结果未知时草稿保留](../../output/playwright/goal-06/network-result-unknown-draft-retained.png)
- [双浏览器旧版本冲突](../../output/playwright/goal-06/two-browser-stale-version-conflict.png)
- [最终项目甲 600.00、总额 850.00、余额 150.00](../../output/playwright/goal-06/final-budget-alpha-600-total-850-balance-150.png)

## Goal 07 可依赖的指标接口与口径

- 单笔权威付款可调用 `GET /api/v1/contract-years/{contractYear}/execution-lines/{executionLineId}/payment-allocations`。`PaymentAllocationSourceView` 已返回分字符串形式的 `sourcePaymentAmountCents`、`allocatedAmountCents`、`remainingUnallocatedCents`、`hasHiddenAllocations` 和受范围裁剪的明细；总额和余额不会因目标隐藏而失真。
- 单个预算目标可调用 `GET /api/v1/budget-years/{budgetYear}/contract-details/{detailId}/payment-allocations`。`PaymentAllocationTargetView` 返回目标收到金额和来源余额；两个方向的分摊 ID、金额、active 与版本来自同一服务端事实。
- 汇总指标继续通过已存在的 `GET /api/v1/reporting/overview`、`POST /api/v1/reporting/query` 和 `POST /api/v1/reporting/details/query` 发布，不应让浏览器遍历单笔接口自行汇总。
- Goal 07 扩展 `BUDGET_PROJECT_PAID` 时，必须按 active `contract_payment_allocation.allocation_amount_cents` 统计，并按 `target_model` 同时连接 `CONTRACT_DETAIL` 与 `LEGACY_MONTHLY` 目标，再通过目标预算项目执行 DataScope；不能只统计旧月度目标，也不能用合同付款金额替代分摊金额。该来源变化应提升指标 `definitionVersion` 并同步注册表、OpenAPI、明细查询和防重复统计测试。
- `CONTRACT_PAID` 仍只读取权威 `PAID` 履约行；`BUDGET_PROJECT_PAID` 只读取有效分摊。两者是不同指标事实，不能相加为同一个“实际支付”。

## 未解决事项与边界

- 当前经营指标文档中的 `BUDGET_PROJECT_PAID` 仍描述为只连接历史月度明细；Goal 07 必须按上面的双目标口径升级后，才能把新版分摊纳入概览。
- 历史月度目标存在零个或多个新版候选时保持历史目标，不自动猜测；后续如需处理，应提供显式、可审计转换流程。
- 浏览器验收生成的两个临时分摊记录采用停用留痕而非物理删除，符合分摊审计模型；最终有效事实仍只有 `600.00 + 250.00`。
- **“核销金额超过本行支付金额”仍是单独待确认的预算规则，不是支付分摊逻辑，也未在 Goal 06 中用分摊余额替代或推断。**

未提交、未 push、未创建 PR；未停止、重建或删除 5002 开发栈的服务、容器、卷或网络。

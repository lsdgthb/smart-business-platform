# Goal 11 支付分摊前台收口验收记录

验收日期：2026-12-17。

本 Goal 严格以 `doc/数据录入原型.html`（V21）和 `doc/数据录入系统.docx`（PRD V1.0）为产品基线。本期只收口面向普通业务用户的支付分摊展示；合同实际支付、预算支付金额、计提、核销、纳入当年预算金额及历史分摊的财务一致性规则均未改变。

实现和写入验收使用独立 `http://127.0.0.1:5008` 环境，仅重建该环境的 frontend。5002 开发栈未停止、重建或写入，后端和 MySQL 未暴露到宿主机，未访问 `D:\yingxuan-work\`。

## 验收结论

八项需求均已完成：普通业务页面不再展示支付分摊；已有历史分摊仍可由平台管理员通过正常管理入口查询并撤回。后端接口、数据库表、历史金额、版本、审计以及既有权限和财务保护全部保留。

| 需求 | 实现结果 | 验收证据 |
| --- | --- | --- |
| 1. 删除合同履约表「支付分摊」按钮 | 删除合同操作列的分摊动作、页面抽屉状态和事件绑定，其他合同列及交互未调整。 | [普通经理合同页](../../output/playwright/goal-11/02-manager-contract-without-allocation.png) |
| 2. 隐藏预算填报表「支付分摊」列 | 删除预算分摊列、单元格渲染器和抽屉入口；遇到受保护的历史分摊时，中文提示改为联系平台管理员先撤回。 | [普通经理预算页](../../output/playwright/goal-11/01-manager-budget-without-allocation.png) |
| 3. 隐藏经营概览分摊指标及说明 | 前端过滤 `BUDGET_PROJECT_PAID`，因此 KPI、五年对比和指标下钻均不展示；月度图说明改为“仅统计合同履约表中已支付条款的实际支付金额”。后端指标和报表底层接口未删除。 | [普通经理经营概览](../../output/playwright/goal-11/03-manager-overview-without-allocation.png) |
| 4. 保留权限受控的历史查询和撤回 | 新增管理入口 `/admin/payment-allocations`（“历史支付分摊”），导航仅 `IAM_ADMIN` 可见；页面仍要求 `CONTRACT_VIEW + BUDGET_VIEW`，撤回仍要求 `BUDGET_EDIT + EditGrant`。管理抽屉只能查询、撤回有效记录，不能新增、更正或恢复。 | [管理员入口](../../output/playwright/goal-11/04-admin-history-entry.png) · [仅撤回抽屉](../../output/playwright/goal-11/05-admin-history-withdraw-only.png) · [撤回后](../../output/playwright/goal-11/06-admin-history-withdrawn.png) · [刷新回读](../../output/playwright/goal-11/07-admin-history-refresh-readback.png) |
| 5. 保留后端、数据库、历史数据、审计和一致性保护 | 本 Goal 未修改后端、OpenAPI、生成客户端或数据库迁移。撤回继续调用现有版本化停用命令，不物理删除记录。 | 见下方数据库与审计对账。 |
| 6. 不改变金额计算规则 | 合同、预算保存及报表计算代码未改；只删除普通页面入口并过滤一个前端展示指标。 | 全量前端测试、生产构建和数据库金额回读。 |
| 7. 调整测试并完成页面回归 | 增加普通页面隐藏、管理员导航权限、历史页权限和仅撤回模式的回归断言；在 5008 使用真实经理、管理员会话复验。 | 31 个测试文件、151/151 单测通过；详见“测试结果”。 |
| 8. 不修改其他页面布局和交互 | 本 Goal 的 UI 变化限定在上述入口、列、指标说明和新增管理页；二次授权层级只修复管理抽屉遮挡授权对话框的问题。 | 原型／实现同尺寸截图及页面回归。 |

## 历史撤回的数据库和页面对账

真实浏览器验收从管理导航进入“历史支付分摊”，对记录 `47299b4d-9a15-481d-be99-abea493ea753` 执行二次授权并撤回。

| 项目 | 撤回前 | 撤回后 | 结论 |
| --- | --- | --- | --- |
| 页面已分摊／待分摊 | 600.00 元／400.00 元 | 0.00 元／1,000.00 元 | 页面金额按有效记录重新汇总。 |
| 分摊金额 | `60000` 分 | `60000` 分 | 历史金额未删除或改写。 |
| 来源和预算目标 | 原绑定 | 完全相同 | 关联关系保留。 |
| `active` | `1` | `0` | 撤回是版本化停用。 |
| 字符串版本 | `"0"` | `"1"` | 乐观锁版本正常推进。 |
| 审计 | 撤回前基线 | 新增 `RETIRED / SUCCESS`，before=true、after=false | 撤回动作可审计。 |

刷新页面后记录仍显示为“已停用”、版本 1，且不提供“恢复”入口。Session、CSRF、服务端 Permission、DataScope、EditGrant、幂等、乐观锁、审计和年度关闭保护没有被前端管理入口绕过。

## V21 原型／实现同尺寸对照

以下四张均经文件尺寸回读确认为 1440×900：

| 页面 | V21 原型 | 当前实现 |
| --- | --- | --- |
| 预算填报表 | [原型 1440×900](../../output/playwright/goal-11/08-prototype-budget-1440x900.png) | [实现 1440×900](../../output/playwright/goal-11/10-implementation-budget-1440x900.png) |
| 合同履约表 | [原型 1440×900](../../output/playwright/goal-11/09-prototype-contract-1440x900.png) | [实现 1440×900](../../output/playwright/goal-11/11-implementation-contract-1440x900.png) |

本 Goal 没有调整两张业务整表的其他布局；对照图仅用于确认支付分摊入口收口后的页面范围。

## 修改文件

应用导航与权限：

- `frontend/src/app/AppLayout.vue`
- `frontend/src/app/permission.ts`
- `frontend/src/app/router.spec.ts`

普通业务页面：

- `frontend/src/features/contract/ContractSheetPage.vue`
- `frontend/src/features/contract/ContractSheetPage.spec.ts`
- `frontend/src/features/contract/contractColumns.ts`
- `frontend/src/features/budget/BudgetSheetPage.vue`
- `frontend/src/features/budget/BudgetSheetPage.spec.ts`
- `frontend/src/features/budget/budgetColumns.ts`
- `frontend/src/features/overview/OverviewPage.vue`
- `frontend/src/features/overview/OverviewPage.spec.ts`
- `frontend/src/features/overview/charts/MonthlyPaidLineChart.vue`

历史管理路径：

- `frontend/src/features/admin/PaymentAllocationHistoryPage.vue`
- `frontend/src/features/admin/PaymentAllocationHistoryPage.spec.ts`
- `frontend/src/features/payment-allocation/PaymentAllocationDrawer.vue`
- `frontend/src/features/payment-allocation/PaymentAllocationDrawer.spec.ts`
- `frontend/src/features/payment-allocation/usePaymentAllocationDrawer.ts`
- `frontend/src/features/auth/EditGrantDialog.vue`

设计与实施记录：

- `docs/superpowers/specs/2026-12-17-goal-11-payment-allocation-visibility-design.md`
- `docs/superpowers/plans/2026-12-17-goal-11-payment-allocation-visibility.md`
- `docs/acceptance/goal-11-payment-allocation-visibility.md`

工作区中 `BusinessSheet.vue`、`useGridClipboard.ts`、`BudgetProjectCreateDialog.vue`、`viewportCenteredCell.*`、`V16__seed_contract_enum_dictionaries.sql`、Goal 10 E2E 文件和 Word 临时锁文件属于既有修改，本 Goal 未删除或覆盖。

## 测试与环境结果

- `pnpm run test`：31 个测试文件、151/151 通过。
- `pnpm run lint`：通过，0 warning。
- `pnpm run build`：`vue-tsc --noEmit` 与 Vite 生产构建通过，146 个模块；仅有既有的大 chunk 提示。
- 真实浏览器：普通经理看不到预算列、合同按钮、概览指标和管理入口；管理员可查询并撤回，刷新后状态和版本保持。
- 为浏览器验收，仅在 5008 隔离库重置了 `goal10.admin`、`goal10.manager`、`goal10.leader` 的测试密码哈希；角色、权限、DataScope 和业务数据未扩权。
- 临时原型截图服务和本 Goal 新开的 Playwright 会话已关闭；既有验收会话未操作。5008 隔离栈保持运行，5002 开发栈未操作。
- `git diff --check` 通过；未提交、未 push、未创建 PR。

## 后续可依赖接口和组件

- 历史来源查询：`GET /api/v1/contract-years/{contractYear}/execution-lines/{executionLineId}/payment-allocations`。
- 历史目标查询：`GET /api/v1/budget-years/{budgetYear}/contract-details/{detailId}/payment-allocations`。
- 版本化撤回：现有 `/api/v1/budget-years/{year}/payment-allocations` 写入接口，继续使用原权限和并发保护。
- 前端复用组件：`PaymentAllocationDrawer.vue` 的 `withdrawOnly` 模式；普通业务页面不得重新启用其新增、更正或恢复能力。

## 未解决事项和停止点

1. “核销金额超过本行支付金额”的业务规则仍单列待确认；本 Goal 没有裁定或改变现有行为。
2. Vite 主包超过 500 kB 的既有提示仍存在，不影响本 Goal 验收。
3. 本 Goal 到此停止，等待独立复审。

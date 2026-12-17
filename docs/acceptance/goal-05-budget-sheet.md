# Goal 05 年度预算填报整表验收

## 交付范围

Goal 05 已将预算页切换到 Goal 04 的无月份 `DETAIL` 模型。经理可从固定分类目录的新年度空树中新增项目，经正常页面入口搜索并关联受权的跨年合同，逐合同填写支付、核销和执行备注，再以差量请求保存。年度预计支出和逐行纳入当年预算金额均只显示服务端公式结果。

本 Goal 的主要修改文件：

- 整表基础能力：[BusinessSheet.vue](../../frontend/src/components/business-sheet/BusinessSheet.vue)、[useGridClipboard.ts](../../frontend/src/components/business-sheet/useGridClipboard.ts)及其测试。
- 预算聚合与表格模型：[budgetApi.ts](../../frontend/src/features/budget/budgetApi.ts)、[budgetRows.ts](../../frontend/src/features/budget/budgetRows.ts)、[useBudgetDetailDraft.ts](../../frontend/src/features/budget/useBudgetDetailDraft.ts)、[budgetColumns.ts](../../frontend/src/features/budget/budgetColumns.ts)及对应测试。
- 页面入口与交互：[BudgetSheetPage.vue](../../frontend/src/features/budget/BudgetSheetPage.vue)、[BudgetProjectCreateDialog.vue](../../frontend/src/features/budget/BudgetProjectCreateDialog.vue)、[BudgetContractPicker.vue](../../frontend/src/features/budget/BudgetContractPicker.vue)、[BudgetCategoryCell.vue](../../frontend/src/features/budget/BudgetCategoryCell.vue)、[BudgetContractCell.vue](../../frontend/src/features/budget/BudgetContractCell.vue)及对应测试。
- 隔离浏览器验收：[goal-05-budget-sheet.spec.ts](../../frontend/tests/e2e/goal-05-budget-sheet.spec.ts)、[budget-contract.spec.ts](../../frontend/tests/e2e/budget-contract.spec.ts)、[concurrency.spec.ts](../../frontend/tests/e2e/concurrency.spec.ts)。
- 验收夹具与保存安全修复：[E2eFixtureInitializer.java](../../backend/src/main/java/com/smartbusiness/platform/e2e/E2eFixtureInitializer.java)、[BudgetDetailApplicationService.java](../../backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetDetailApplicationService.java)、[BudgetContractDetailIT.java](../../backend/src/test/java/com/smartbusiness/platform/budget/BudgetContractDetailIT.java)。
- 实施计划：[2026-12-13-goal-05-budget-sheet.md](../superpowers/plans/2026-12-13-goal-05-budget-sheet.md)。

## 实际业务验收

2026-12-13 在 `smart-business-platform-e2e` 隔离环境通过正常页面入口完成。隔离 backend、frontend 和 MySQL 均只使用容器端口，没有宿主机端口映射；未访问或操作 `localhost:5002`。

| 场景 | 实际结果 |
| --- | --- |
| 空年度与固定目录 | 切换到 2027 年时项目为 `0`、合同明细为 `0`，费用性 1–3 类和资本性 4–7 类仍完整显示；5–7 类无二级分类时新增入口位于一级分类。分类和计数来自完整树，不取当前筛选行数。 |
| 正常入口新增项目 | 从固定分类的“新增项目”打开对话框，新项目立即出现在内存整表并标记未保存；有限范围账号必须选择授权归属，归属字段与业务分类字段分开。 |
| 跨年关联合同 | 在 2026 预算中按编号搜索并选择 2025 合同 `E2E-CONTRACT-2025`，候选同时显示编号、名称和合同年度；合同编号和名称在整表中只读。新增明细插在该项目原有明细上方。 |
| 二维粘贴与只读保护 | 一次粘贴两行支付状态和日期，中文“已计提／已支付”转换为业务码。向公式列粘贴被原子拒绝并显示中文原因；公式列也不能通过键盘编辑。 |
| 金额与公式回读 | 两条支付金额为 `250,000.00`、`180,000.00` 元，第一条核销 `5,000.00` 元。保存刷新后年度预计为 **430,000.00 元**，两行纳入当年预算分别为 **245,000.00 元**、**180,000.00 元**。 |
| 筛选、排序和滚动 | 合同编号、合同名称、支付状态和执行备注可分别叠加文本筛选；支付、核销及项目金额按分整数字符串精确排序；日期列使用日期区间筛选。横向滚动到核销尾列时分类和项目列保持冻结。 |
| 保存失败恢复 | 服务器结果未知时保留内存草稿并复用同一幂等键安全重试；草稿继续变化会作废旧键。切换年度前确认放弃后，不把上一年度草稿带入新年度。 |
| 双浏览器冲突 | 两个会话分别把同一合同明细支付金额改为 `260,000.00` 和 `270,000.00` 元，后保存方看到合同身份、服务器值和本地草稿值；本地草稿未被覆盖。 |

## 差量保存 P1 修复

浏览器冲突验收暴露出后端把差量请求中省略的兄弟明细当作停用，并且只用本次提交明细重算公式。现已改为：在同一事务锁定项目现有明细，将本次新增／修改／停用差量应用到完整现状；请求中未出现的兄弟明细保持有效、版本和金额不变；公式按应用差量后的完整有效明细计算。

回归 `differentialSaveUpdatesOneDetailWithoutRetiringOrDroppingTheOmittedSiblingFromFormula` 使用两条明细：一条从 `100` 分改为 `150` 分，另一条 `200` 分完全不提交。响应年度预计为 `350` 分，未提交明细仍有效、版本仍为字符串 `0`、金额仍为 `200` 分。

## 验证结果

- `pnpm lint`：通过，0 warning。
- `pnpm typecheck`：通过。
- `pnpm test`：25 个测试文件、102 项测试全部通过。
- `pnpm build`：生产构建通过，128 个模块完成转换；Vite 提示主包大于 500 kB，该性能提示不影响本 Goal 的功能验收。
- 一次性空 schema 应用 V1–V13 后运行 `BudgetContractDetailIT,BudgetDetailFormulaTest`：20 项通过，0 失败、0 错误、0 跳过；测试完成后删除临时 schema。
- 隔离 Playwright 截图验收 `goal-05-budget-sheet.spec.ts`：2 项通过。
- 隔离 Playwright 最终回归 `budget-contract.spec.ts`、`concurrency.spec.ts`、`goal-05-budget-sheet.spec.ts`：5 项通过；1 项跳过的是仅在设置 `E2E_EVIDENCE_DIR` 时执行的原型截图用例，该用例已在前一条截图验收中通过。
- E2E 的固定预算项目名称已改为每次运行的唯一名称，重复运行不会因“输入值等于库中现值”误报没有修改。

最终浏览器命令曾有一次在测试启动前因 Corepack 访问 npm 注册表超时退出；随后直接使用隔离卷内已安装的 Playwright 重跑并得到上述通过结果。此网络失败没有进入产品测试，也未被计为通过证据。

## V21 同尺寸对照和截图

原型与实现主图均使用 1440×900、相同设备缩放比：

- [V21 预算原型 1440×900](evidence/goal-05/prototype-v21-budget-1440x900.png)
- [预算实现 1440×900](evidence/goal-05/implementation-budget-1440x900.png)
- [2027 空分类树](evidence/goal-05/empty-category-tree.png)
- [正常入口新增项目](evidence/goal-05/new-budget-project.png)
- [2026 预算搜索 2025 合同](evidence/goal-05/cross-year-contract-picker.png)
- [核销尾列与冻结列](evidence/goal-05/writeoff-tail-and-frozen-columns.png)
- [980×720 窄屏](evidence/goal-05/narrow-screen.png)
- [双浏览器同一明细冲突](evidence/goal-05/two-browser-conflict.png)

实现保留 V21 的固定分类树、项目纵向合并、逐合同明细、金额元制和尾列顺序。业务整表导出与可回导工作簿属于 Goal 09，因此本页暂不恢复原型顶部的导出入口。

## 未解决事项

- `writeOffAmountCents > paymentAmountCents` 的最终财务规则仍待确认。当前服务端返回 422 `BUDGET_WRITE_OFF_RULE_PENDING`、整批零写入，页面显示中文说明；未在前端猜测最终规则。
- 当前预算查询只投影 `businessGroupId`、`ownerId`，没有业务组和负责人中文名称。页面没有显示 UUID，以免把技术标识暴露给经理，但因此尚未恢复 V21 的“组别／负责人”展示列。需要后续增加受 DataScope 保护的中文名称投影并同步 OpenAPI 后才能消除此差异。
- 生产构建的 JavaScript 主包约 1.27 MB（gzip 约 370 kB），Vite 给出拆包提示；这是性能优化项，不影响本 Goal 财务行为。

## Goal 06 可复用接口与组件

- `POST /api/v1/budget-years/{year}/projects/query` 返回稳定的项目、`contractDetails`、合同显示状态、分整数字符串和字符串版本。
- `POST /api/v1/budget-years/{year}/projects/detail-batch-save` 接受项目根与逐明细差量；省略兄弟明细不会停用或漏算，幂等、乐观锁、DataScope、EditGrant、年度关闭和审计保护继续有效。
- `BudgetDetailGridRow` 使用合同明细 ID 作为行身份；`useBudgetDetailDraft` 保留项目／明细临时身份、差量、未知结果重试身份和冲突草稿，可作为分摊抽屉定位预算目标的前端基础。
- `BudgetContractPicker` 已具备受权服务端搜索、跨年候选、编号／名称显示、分页和请求取消；Goal 06 的分摊目标候选可沿用同类交互，但必须调用分摊专用的受限查询。
- `ConflictResolutionDrawer` 已能展示合同明细级金额差异；Goal 06 可扩展同一抽屉模式显示分摊版本冲突。

未提交、未 push、未创建 PR；未停止、重建或删除 5002 开发栈的服务、容器或卷。

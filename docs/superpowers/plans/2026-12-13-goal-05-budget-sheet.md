# Goal 05 Annual Budget Sheet Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 经理可从空年度按固定分类新建预算项目，逐行关联受权跨年合同，填写支付、核销与备注，并在保存刷新后得到服务端公式金额和完整冲突恢复能力。

**Architecture:** 以 `BudgetProject` 为聚合根维护纯内存草稿，新增预算专用 draft composable 负责根／明细的差量变更和临时身份；`budgetRows.ts` 只负责把聚合根展平为 AG Grid 行。API 网关只使用 Goal 04 的 `/detail-batch-save` 与跨年 `/contracts/options` 契约，公式字段、合同名称和固定分类始终只读。

**Tech Stack:** Vue 3.5、TypeScript 5.9、Pinia、AG Grid 34、Vitest、Vue Test Utils、Playwright、OpenAPI 3。

## Global Constraints

- 保留同源 Session、CSRF、服务端 Permission、DataScope、EditGrant、幂等性、乐观锁、审计及年度关闭保护。
- 金额在网络和草稿中使用分整数字符串，界面显示元、千分位和两位小数；版本保持字符串。
- 业务草稿只放内存；不使用 localStorage、sessionStorage 或持久化 Pinia。
- 固定分类目录对所有用户只读；预算无月份；预算年度与合同年度分开。
- 公式字段 `annualExpectedExpenditureCents` 与 `includedInAnnualBudgetCents` 不得由键盘、粘贴或请求体写入。
- 核销超过本行支付的规则仍标为待确认，不在前端猜测或预先拒绝。
- 不访问 `D:\yingxuan-work\`，不操作 `localhost:5002` 开发栈；写入、并发和截图只使用隔离验收环境。
- 保留工作区已有修改；不提交、push 或创建 PR。

---

### Task 1: Goal 04 API adapter and pure aggregate-to-grid model

**Files:**
- Modify: `frontend/src/features/budget/budgetApi.ts`
- Modify: `frontend/src/features/budget/budgetRows.ts`
- Create: `frontend/src/features/budget/budgetRows.spec.ts`

**Interfaces:**
- Consumes: generated `BudgetProject`, `BudgetContractDetail`, `BudgetDetailProjectUpsertRequest`, `ContractOption`, `ContractOptionPage`.
- Produces: `fetchBudgetServerRows(year, signal)`, `searchBudgetContractOptions(query, signal)`, `saveBudgetDetailProjects(year, projects, baselines, key)`, `flattenBudgetProjects(branches, projects)`, `toBudgetProjectUpsert(project, baseline)`.

- [x] **Step 1: Add a failing pure-model test for DETAIL projects and empty categories**

  Assert that two active details become two stable grid rows, an inactive detail is omitted, a project without detail still has one insert anchor row, and an empty category has one “新增项目” placeholder.

- [x] **Step 2: Run the focused test and confirm RED**

  Run: `pnpm exec vitest run src/features/budget/budgetRows.spec.ts`

  Expected: FAIL because the DETAIL flattening API and fields do not exist.

- [x] **Step 3: Implement generated-type aliases and DETAIL flattening**

  Use detail IDs as row IDs, project IDs as `sourceId`, preserve `contractDisplayStatus`, `contractNumber`, and `contractName` returned on linked rows, and order expense classes 1–3 before capital classes 4–7 using dictionary order rather than labels.

- [x] **Step 4: Add a failing API adapter test for differential child saves**

  Assert that the request targets `/api/v1/budget-years/2026/projects/detail-batch-save`, omits formula and legacy fields, includes only changed/new/retired detail commands for an existing project, and searches `/api/v1/contracts/options?search=...` without forcing the budget year.

- [x] **Step 5: Implement the adapter and run focused tests GREEN**

  Keep CSRF, same-origin credentials, idempotency key, cursor loop validation, and Chinese business error mapping.

---

### Task 2: Budget aggregate in-memory draft

**Files:**
- Create: `frontend/src/features/budget/useBudgetDetailDraft.ts`
- Create: `frontend/src/features/budget/useBudgetDetailDraft.spec.ts`

**Interfaces:**
- Consumes: `BudgetProject`, `BudgetContractDetail`, `SheetCellUpdate`.
- Produces: `setBaseline`, `insertProject`, `insertDetail`, `applyGridUpdates`, `retireDetail`, `discard`, `startSave`, `finishSave`, `acceptSaved`, `changedProjects`, `isDirty`, `conflict`.

- [x] **Step 1: Write a failing test for updating only the selected detail**

  Start with two details, update the second detail payment amount, and assert the first detail and root financial facts are byte-for-byte unchanged while one aggregate root is dirty.

- [x] **Step 2: Implement immutable project/detail updates and temporary IDs**

  Temporary IDs use `draft-project-*` and `draft-detail-*`; each detail row update resolves through `{projectId, detailId}` and never aliases to another child.

- [x] **Step 3: Write a failing test for insertion, retirement, discard, and 100-root limit**

  Assert insertion is visible immediately, a persisted child becomes `active: false`, an unsaved child is removed, discard restores the baseline, and a paste crossing 100 roots applies nothing.

- [x] **Step 4: Implement retry identity and saved-ID replacement**

  Preserve one idempotency key for an unchanged unknown-result retry; invalidate it on any subsequent draft mutation; replace temporary project/detail IDs from the server response on success.

- [x] **Step 5: Run draft tests GREEN**

  Run: `pnpm exec vitest run src/features/budget/useBudgetDetailDraft.spec.ts`

---

### Task 3: V21 budget columns, formula protection, filters and sorting

**Files:**
- Modify: `frontend/src/features/budget/budgetColumns.ts`
- Modify: `frontend/src/components/business-sheet/useGridClipboard.ts`
- Modify: `frontend/src/components/business-sheet/useGridClipboard.spec.ts`
- Modify: `frontend/src/components/business-sheet/BusinessSheet.vue`
- Modify: `frontend/src/features/budget/budgetRows.spec.ts`

**Interfaces:**
- Consumes: flattened `BudgetGridRow` with project and detail identifiers.
- Produces: editable project/detail column definitions and clipboard metadata with literal dictionary aliases.

- [x] **Step 1: Add failing tests for V21 field order and editability**

  Assert the visible tail is 支付状态、支付日期、支付金额、纳入当年预算金额、核销金额、核销时间、预算执行备注; `annualExpectedExpenditureCents`, `includedInAnnualBudgetCents`, classifications, contract name and linked contract identity are read-only.

- [x] **Step 2: Define project and detail columns**

  Project columns vertically span the project group; detail columns remain per-row. Enable literal text filters, date filters with range support, and sortable numeric comparators over cents strings while retaining project groups during sort.

- [x] **Step 3: Add failing clipboard tests**

  Assert Chinese values `已支付`/`已计提` map to `PAID`/`ACCRUED`, cross-year contract IDs are accepted, and formula/reference columns reject keyboard and 2-D paste edits atomically.

- [x] **Step 4: Implement clipboard dictionary label mapping and flat-row identity opt-out**

  Add an explicit BusinessSheet prop controlling whether emitted updates retain detail row IDs; do not globally change contract-sheet behavior.

- [x] **Step 5: Run focused column and clipboard tests GREEN**

---

### Task 4: New project flow within fixed classifications

**Files:**
- Create: `frontend/src/features/budget/BudgetProjectCreateDialog.vue`
- Create: `frontend/src/features/budget/BudgetProjectCreateDialog.spec.ts`
- Modify: `frontend/src/features/budget/BudgetCategoryCell.vue`
- Modify: `frontend/src/features/budget/BudgetSheetPage.vue`
- Modify: `frontend/src/features/budget/BudgetSheetPage.spec.ts`

**Interfaces:**
- Consumes: selected classification branch and authorized ownership candidates already exposed by the page session.
- Produces: a DETAIL project draft with category codes, required project name, capital dates when applicable, and scope ownership separate from business category fields.

- [x] **Step 1: Add a failing page behavior test for an empty classification tree**

  Click the visible add affordance on a permitted primary/secondary category, enter a project name, confirm, and assert the new project is visible and dirty without making a server request.

- [x] **Step 2: Implement accessible project creation dialog**

  Use labelled native inputs, initial focus, Escape/cancel behavior, required validation, and a classification summary that cannot be edited.

- [x] **Step 3: Add a failing test for 5–7 classes without secondary categories**

  Assert the add action appears beside the primary category and inserts into that primary category with `secondaryCategoryCode: null`.

- [x] **Step 4: Wire project insertion and category-derived counts**

  Counts derive from the real classification tree and active projects, never from rendered or filtered row counts.

- [x] **Step 5: Run creation tests GREEN**

---

### Task 5: Contract detail insertion and cross-year contract search

**Files:**
- Create: `frontend/src/features/budget/BudgetContractPicker.vue`
- Create: `frontend/src/features/budget/BudgetContractPicker.spec.ts`
- Modify: `frontend/src/features/budget/BudgetSheetPage.vue`
- Modify: `frontend/src/features/budget/BudgetSheetPage.spec.ts`

**Interfaces:**
- Consumes: `searchBudgetContractOptions({ search, cursor, limit })`.
- Produces: selected `{contractId, contractFiscalYear, contractNumber, name}` and a new budget contract detail inserted above existing detail rows.

- [x] **Step 1: Add a failing picker test for number/name search**

  Type a literal query, debounce, and assert candidates show both contract number and name; select a 2025 contract while the budget year is 2026.

- [x] **Step 2: Implement accessible paged picker with stale-request cancellation**

  Do not preload all contracts or filter client-side. Preserve exact server `id` and `year`; expose loading, no-result, failure, and linked-but-unavailable states in Chinese.

- [x] **Step 3: Add a failing page test for filtered insertion visibility**

  With a column filter active, click “＋新增合同”; assert filters are cleared only when necessary, the new row appears above existing details, receives focus, and one click creates exactly one row.

- [x] **Step 4: Wire insert action and read-only contract display**

  New details default to `ACCRUED`; contract number/name become display references and never enter editable root fields.

- [x] **Step 5: Run picker and page tests GREEN**

---

### Task 6: Save, formula refresh, validation and failure recovery

**Files:**
- Modify: `frontend/src/features/budget/BudgetSheetPage.vue`
- Modify: `frontend/src/features/budget/BudgetSheetPage.spec.ts`
- Modify: `frontend/src/features/budget/budgetApi.ts`

**Interfaces:**
- Consumes: `saveBudgetDetailProjects` and budget aggregate draft.
- Produces: exact DETAIL request, server-version baseline refresh, Chinese errors, retry and conflict behavior.

- [x] **Step 1: Add a failing worked-example test**

  Save details of `25000000` and `18000000` cents with first-row write-off `500000`; assert the request has no formulas and the response renders annual expected `430,000.00` yuan and included amounts `245,000.00`/`180,000.00` yuan.

- [x] **Step 2: Switch the page to DETAIL batch save**

  Keep edit-grant and fiscal-year gates, 5,000 editable-cell/server validation, 100-root client guard, same-key unknown retry, and synchronous edit freeze during a request.

- [x] **Step 3: Add failing tests for server rejection and refresh recovery**

  Cover permission denial, closed year, invalid payment status, unknown transport result, subsequent edit invalidating the key, and a reload that never leaks the previous year's draft.

- [x] **Step 4: Implement Chinese problem mapping and reload-safe state transitions**

  Do not add a local “核销不得超过本行支付” rule; display `BUDGET_WRITE_OFF_RULE_PENDING` as the explicitly pending financial rule.

- [x] **Step 5: Run page tests GREEN**

---

### Task 7: Detail-aware optimistic conflict comparison

**Files:**
- Modify: `frontend/src/features/budget/BudgetSheetPage.vue`
- Modify: `frontend/src/components/business-sheet/ConflictResolutionDrawer.vue`
- Modify: `frontend/src/features/budget/BudgetSheetPage.spec.ts`

**Interfaces:**
- Consumes: reloaded server projects after `OPTIMISTIC_LOCK_CONFLICT`.
- Produces: `detailDifferences` showing project, contract number/name, field, server value, and local draft value.

- [x] **Step 1: Add a failing two-session-style component test**

  Change the second detail payment amount, return a newer server version, and assert the drawer names that detail and shows both formatted amounts without claiming unchanged fields conflict.

- [x] **Step 2: Build complete project/detail field comparisons**

  Compare every editable project and detail field, including status, dates, write-off and remarks; retain the entire local in-memory draft.

- [x] **Step 3: Add a failing test for inserted/removed detail conflicts**

  Show “服务器已删除／本地新增” using stable contract identity instead of raw internal field names.

- [x] **Step 4: Implement drawer rendering and run tests GREEN**

---

### Task 8: Integrated verification and V21 same-size evidence

**Files:**
- Modify: `frontend/tests/e2e/budget-contract.spec.ts`
- Create: `frontend/tests/e2e/goal-05-budget-sheet.spec.ts`
- Modify: `docs/acceptance/goal-05-budget-sheet.md`
- Create evidence under: `docs/acceptance/evidence/goal-05/`

**Interfaces:**
- Consumes: isolated e2e backend/MySQL and the normal routed UI.
- Produces: deterministic UI evidence and acceptance record.

- [x] **Step 1: Update E2E to operate through the normal budget page**

  Cover empty tree, create project, cross-year search, add two details, enter payment/write-off values, save, refresh, and verify formulas; do not replace business actions with direct API calls.

- [x] **Step 2: Add keyboard, paste, narrow-screen, frozen-column and conflict scenarios**

  Verify Tab/F2 behavior, 2-D paste, read-only rejection, filter/sort, horizontal/vertical scroll, and two browser contexts editing the same detail.

- [x] **Step 3: Run static and unit gates**

  Run: `pnpm lint`, `pnpm typecheck`, `pnpm test` in `frontend/`.

- [x] **Step 4: Run isolated browser acceptance**

  Use only the isolated compose project; confirm backend/MySQL have no host ports and leave `localhost:5002` untouched.

- [x] **Step 5: Capture same viewport V21/implementation comparisons**

  Capture the V21 budget prototype and implementation at the same viewport and device scale, plus empty tree, new project, cross-year picker, frozen scroll, write-off tail, and conflict drawer.

- [x] **Step 6: Complete acceptance record**

  List modified files, commands and exact results, evidence paths, unresolved items (including the pending over-write-off rule), and the interfaces/components Goal 06 can rely on.

## Self-review

- Spec coverage: every Goal 05 execution bullet and completion-evidence item maps to Tasks 1–8.
- Explicitly excluded: full V3 import/export remains Goal 09; payment allocation drawer remains Goal 06.
- No financial rule is invented for over-write-off; the server pending decision remains visible.
- Type consistency: all write payloads use generated DETAIL request names and all formulas remain response-only.
- Placeholder scan: no TBD/TODO or unspecified implementation step remains.

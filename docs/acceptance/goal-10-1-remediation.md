# Goal 10.1 独立终验问题整改与二次验收

验收日期：2026-12-17。

本次为 Goal 10 独立终验后的增量整改，产品口径继续以 `doc/数据录入原型.html`（V21）、`doc/数据录入系统.docx`（PRD V1.0）和 `doc/前端原型实现偏差复盘与交接说明.md` 为准。整改和写入验收使用 `http://127.0.0.1:5008`（Compose 项目 `sbp-goal10-blank`）及独立测试 MySQL；后端和 MySQL 没有暴露宿主端口。5002 开发栈未停止、重建或写入，未访问 `D:\yingxuan-work\`。

## 二次验收结论

P1-01 至 P2-04 均已复现、修复并增加回归测试。浏览器通过正常页面入口完成 3 组真实业务验收；财务事实和不可见关联在页面操作后均通过数据库只读查询回账。Session、CSRF、Permission、DataScope、EditGrant、幂等、乐观锁、审计和年度关闭保护均保留。

“核销金额超过本行支付金额”的业务规则仍单列待确认。本次没有自行裁定、放宽或绕过该规则。

## P1-01 有效支付分摊阻止预算明细改绑、停用和失去可分摊资格

### 修复前证据与根因

- 修复前预算明细保存只校验合同、年度和字段本身，没有在同一事务内读取该明细的有效分摊。已有分摊的明细仍可改绑合同、停用或由 `PAID` 改为 `ACCRUED`。
- 预算明细更新和分摊新增各自加锁，但锁对象和顺序不一致，预算修改与新增分摊并发时无法保证两条业务约束观察同一状态。
- 回归用例 `activeAllocationBlocksBudgetDetailRebindingRetirementAndNonAllocatableStatus` 在修复前分别暴露三条非法写入路径；`budgetDetailRebindingAndAllocationCreationSerializeToOneConsistentOutcome` 固定了并发反例。

### 修复

- `BudgetApplicationService` 在保存明细时先锁预算项目和合同明细，再锁该明细的有效分摊；存在有效分摊时拒绝改绑合同、停用或切换为不可分摊状态。
- `PaymentAllocationService` 采用“合同根 → 支付行 → 来源分摊 → 预算项目/明细”的稳定锁序；预算修改与分摊写入最终只能有一个合法结果。
- 业务处理路径保留在支付分摊抽屉：经理可先对现有分摊执行“停用/撤回”，刷新确认有效分摊为零后再修改预算明细。停用保留审计记录和字符串版本，不做物理删除。

### 修改文件与验证

- `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetApplicationService.java`
- `backend/src/main/java/com/smartbusiness/platform/budget/infrastructure/BudgetMapper.java`
- `backend/src/main/java/com/smartbusiness/platform/contract/application/PaymentAllocationService.java`
- `backend/src/test/java/com/smartbusiness/platform/budget/PaymentAllocationDetailIT.java`
- `frontend/src/features/payment-allocation/PaymentAllocationDrawer.vue`
- `frontend/src/features/payment-allocation/PaymentAllocationDrawer.spec.ts`

集成测试覆盖改绑、停用、状态切换、先撤回后修改、预算修改与新增分摊并发，以及付款金额下降与新增分摊并发。浏览器中尝试把已分摊的预算明细从“已支付”改为“已计提”时收到中文阻止提示；刷新后仍为“已支付”。证据：[阻止写入](../../output/playwright/goal-10-1/p1-01-active-allocation-blocked.png) · [刷新回读](../../output/playwright/goal-10-1/p1-01-payment-status-readback.png)。

## P1-02 有限权限经理新增异常时选择合法数据归属

### 修复前证据与根因

- 修复前新建异常表单没有数据归属输入，提交体的 `departmentId`、`businessGroupId`、`ownerId` 均为空。服务端对单部门以外的有限 DataScope 无法推导唯一归属，合法经理也会被拒绝。
- “责任部门”是业务说明字段，不能拿它代替 DataScope 归属。

### 修复

- 复用预算、合同已有的范围信息，把授权部门、业务组和负责人转换为归属候选。
- 单一候选自动带入；多个合法候选要求经理显式选择；提交前端与服务端均校验只能选择当前 DataScope 内的归属。
- 数据归属与“责任部门／责任人”两个业务文本字段独立保存。

### 修改文件与验证

- `backend/src/main/java/com/smartbusiness/platform/incident/api/IncidentRequest.java`
- `backend/src/main/java/com/smartbusiness/platform/incident/application/IncidentApplicationService.java`
- `backend/src/test/java/com/smartbusiness/platform/incident/BusinessIncidentIT.java`
- `frontend/src/features/incident/IncidentEditorDrawer.vue`
- `frontend/src/features/incident/IncidentListPage.vue`
- `frontend/src/features/incident/incidentApi.ts`
- `frontend/src/features/incident/IncidentListPage.spec.ts`

后端用例 `managersWithMultipleDepartmentsOrOwnerScopeCanCreateWithAnExplicitLegalOwnership` 覆盖多部门和负责人范围；前端同时覆盖单部门自动带入、多部门选择和单负责人自动带入。真实经理 `goal10.manager` 仅有部门 A、B 范围，在页面选择 B 新建成功。证据：[有限权限经理归属](../../output/playwright/goal-10-1/p1-02-limited-manager-owned-incident.png)。

## P1-03 经营概览年度、下钻和分页异步竞态

### 修复前证据与根因

- 年度切换和指标下钻没有请求代次标识，较早请求晚返回时会覆盖用户最后选择。
- 关闭抽屉不会使在途请求失效；重新打开后，旧响应可能写入新抽屉。
- 分页失败时游标状态与错误状态混合，无法稳定重试同一个 cursor。

### 修复

- 年度概览、首次下钻、后续分页分别使用独立 generation；响应只有在 generation、年度/指标和抽屉实例仍匹配时才能提交状态。
- 关闭抽屉立即递增下钻和分页 generation，清理 loading；重新打开创建新请求代次。
- 仅在分页成功后登记已消费 cursor；失败保留当前行和 cursor，同一“加载更多”可原样重试；同时防止重复 cursor 形成循环。

### 修改文件与验证

- `frontend/src/features/overview/OverviewPage.vue`
- `frontend/src/features/overview/OverviewPage.spec.ts`
- `frontend/src/features/overview/MetricDetailDrawer.vue`
- `frontend/src/features/overview/MetricDetailDrawer.spec.ts`
- `frontend/src/features/overview/overviewApi.ts`

单测通过可控 deferred Promise 逐项验证连续切换年度的逆序响应、两个指标下钻逆序返回、关闭后重新打开、分页失败后以同一 cursor 重试。浏览器使用可控延迟路由得到同样结果。证据：[年度逆序响应](../../output/playwright/goal-10-1/p1-03-overview-reverse-response.png) · [关闭重开及分页恢复](../../output/playwright/goal-10-1/p1-03-detail-reopen-pagination-retry.png)。

## P1-04 普通异常修改保留不可见合同和预算关联

### 修复前证据与根因

- 修复前更新请求把前端当前可见的关联数组当作完整集合。DataScope 裁剪后，不可见关联不会出现在表单中，普通字段保存会被误判为解除关联。
- 不能通过扩大数据权限来让浏览器看见隐藏对象；服务端必须区分“未提交关联变更”和“显式提交新集合”。

### 修复

- 新建请求仍提交完整关联集合；更新请求的合同/预算关联改为可选差量字段。
- 普通字段更新未携带关联字段时，服务端保持现有 active 关联；只有明确提交关联修改时才执行权限校验和差量增停用。
- 服务端仍按当前 DataScope 返回可见关联，隐藏名称和标识不会泄露给浏览器。

### 修改文件与验证

- `backend/src/main/java/com/smartbusiness/platform/incident/api/IncidentUpdateRequest.java`
- `backend/src/main/java/com/smartbusiness/platform/incident/application/IncidentApplicationService.java`
- `backend/src/main/java/com/smartbusiness/platform/incident/infrastructure/BusinessIncidentRepository.java`
- `backend/src/test/java/com/smartbusiness/platform/incident/BusinessIncidentIT.java`
- `frontend/src/features/incident/incidentApi.ts`
- `frontend/src/features/incident/IncidentListPage.vue`
- `frontend/src/features/incident/IncidentListPage.spec.ts`

集成用例 `ordinaryUpdatePreservesContractAndBudgetAssociationsThatBecameInvisible` 使用真实有限 DataScope 验证差量保存。浏览器在候选为空时只更新“后续跟进”，保存和刷新均成功。证据：[保存前隐藏关联](../../output/playwright/goal-10-1/p1-04-hidden-associations-before-save.png) · [保存后回读](../../output/playwright/goal-10-1/p1-04-hidden-associations-saved.png)。

## P2-01 支付分摊候选读取完整分页

### 修复前证据与根因

分摊抽屉只请求候选首屏，服务端默认上限为 50；第 51 笔及之后的合法付款来源或预算目标无法选择。

### 修复、文件与验证

`PaymentAllocationDrawer.vue` 对合同端目标和预算端付款来源统一循环读取签名 cursor，按稳定 ID 去重，并防止服务端重复 cursor；抽屉在全部页面读取完成后再呈现候选。`PaymentAllocationDrawer.spec.ts` 同时覆盖两个方向，并断言第 51 条可见。真实隔离夹具提供 52 条已支付条款，浏览器实际显示第 51 笔。证据：[第 51 笔候选](../../output/playwright/goal-10-1/p2-01-allocation-candidate-51.png)。

## P2-02 合同中文业务整表补齐 V21 字段

### 修复前证据与根因

原中文业务整表只覆盖合同根的部分摘要字段，缺少厂商、项目负责人、合同执行、归档、敞口、部门、采购分类和逐条款财务事实，无法作为 V21 业务阅读整表。

### 修复、文件与验证

- `backend/src/main/java/com/smartbusiness/platform/importexport/ExportService.java`
- `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportDomainIT.java`

导出现在为 37 列中文业务表头，合同根字段在每条支付条款上重复，条款的应付、计提、支付、含税、不含税和进项税逐行取值；字典 code 转为中文标签，金额按元输出两位小数。导出仍是阅读整表，不包含内部 ID/version，也不能作为导入模板。

页面证据：[导出入口](../../output/playwright/goal-10-1/p2-02-contract-business-export-menu.png)。下载文件：[合同业务整表](../../output/playwright/goal-10-1/p2-02-contract-business-export.xlsx)。只读 typed spreadsheet 核验结果：工作表“合同履约表”，37 列、52 条条款数据，全部金额字段满足两位小数；支付状态、计提状态、归档状态、合同状态和敞口均为中文标签。文件内 Unicode 中文正常，未对下载文件做任何改写。

## P2-03 人工异常关联的权限感知回源和状态返回

### 修复前证据与根因

- 人工异常详情只显示关联摘要，缺少合同和预算项目的正常页面回源入口。
- 页面跳转未完整携带异常列表的年度、分区、筛选和分页；返回后上下文丢失。
- 首轮浏览器复验另发现合同回源路径写成 `/contracts`，实际合同整表路由为 `/contract`。单测模拟路由未暴露该错误，真实页面因此无法到达合同整表。

### 修复

- 只为服务端已经按 DataScope 返回的可见关联提供回源按钮；不可见关联继续不返回名称或标识。
- 跳转携带目标 ID、来源标记和编码后的完整 `returnTo`；预算／合同页面定位后提供返回按钮，恢复原筛选和分页。
- 合同路径统一为 `/contract`，并增加合同页真实路由契约回归。

### 修改文件与验证

- `frontend/src/features/incident/IncidentDetailDrawer.vue`
- `frontend/src/features/incident/IncidentListPage.vue`
- `frontend/src/features/incident/IncidentListPage.spec.ts`
- `frontend/src/features/budget/BudgetSheetPage.vue`
- `frontend/src/features/contract/ContractSheetPage.vue`
- `frontend/src/features/contract/ContractSheetPage.spec.ts`

证据：[预算项目回源](../../output/playwright/goal-10-1/p2-03-budget-source-located.png) · [合同回源](../../output/playwright/goal-10-1/p2-03-contract-source-located.png)。两次返回后 `status=RESOLVED`、年度和人工异常分页均保持。

## P2-04 空预算分类占位不伪造 0.00 元

### 修复前证据与根因

空分类为提供“新增项目”入口而生成占位行，但占位行复用了真实项目的金额默认值 `0`，金额渲染器因而显示 `0.00`，把“未录入”伪装成真实零。

### 修复、文件与验证

- `frontend/src/features/budget/budgetRows.ts`
- `frontend/src/features/budget/budgetRows.spec.ts`

占位行的项目金额、年度预计等业务金额保持 `undefined`；真实项目的字符串 `"0"` 原样保留，正常金额也不受影响。单测分别断言未录入、真实零和正常金额。证据：[真实零](../../output/playwright/goal-10-1/p2-04-real-zero-amount.png) · [空分类留空](../../output/playwright/goal-10-1/p2-04-empty-category-blank-amount.png)。

## 数据库修改前后对账

浏览器操作前基线来自 `output/playwright/goal-10-1/fixture.sql`；操作后通过 5008 内部 MySQL 只读查询核对。金额均为分整数字符串语义。

| 对账对象 | 修改前 | 修改后 | 结论 |
| --- | --- | --- | --- |
| 预算合同明细 `eafc…e0804c` | `PAID`，支付 `100000`，原合同 `6c5a…f79f`，active=1 | 完全相同 | 被有效分摊保护的状态修改未落库。 |
| 分摊 `4729…753` | `60000`，active=1，目标 `CONTRACT_DETAIL` | 完全相同 | 阻止路径未改写或停用现有分摊。 |
| 原异常隐藏关联 | 合同 1、预算项目 1 | 合同 1、预算项目 1 | 普通字段更新没有误解除不可见关联。 |
| 原异常后续跟进 | 验收前旧文本 | “Goal 10.1 普通字段修改，隐藏关联必须由服务端保留。”，version=3 | 普通字段实际保存成功。 |
| 最新有限权限异常 | 不存在 | department=B；责任部门为“业务责任部门（非数据归属）” | 数据归属与业务字段独立。 |

经理账号的 DataScope 只包含部门 A、B 两条记录；隐藏合同和预算属于部门 C，因此上述隐藏关联保留不是通过扩大权限取得。

## 浏览器、测试和环境结果

- Goal 10.1 Playwright：3/3 通过，覆盖全部八项问题。视口为 1440×900；13 张截图宽度均为 1440，文件可正常读取。
- 前端 Lint：通过，0 warning。
- 前端单测：29 个文件、142/142 通过。
- 前端生产构建：通过，142 个模块；仅保留既有大 chunk 提示。
- 后端关键隔离测试：`PaymentAllocationDetailIT` 13/13、`ImportExportDomainIT` 21/21、`BusinessIncidentIT` 13/13，共 47/47，0 失败、0 错误、0 跳过，`BUILD SUCCESS`。
- 后端三类测试分别使用全新空 schema `goal101_final_payment_20261217`、`goal101_final_import_20261217`、`goal101_final_incident_20261217`，均从 V1 迁移到 V15；未连接 5002 或 5008 业务库。
- MySQL 8.4 的 `performance_schema.data_locks.LOCK_DATA` 会给 UUID 带引号；`ImportExportDomainIT` 的锁等待观测改为 `REPLACE(LOCK_DATA, CHAR(39), '') = ?`，只修正测试观测，不改变业务锁逻辑。
- OpenAPI 客户端已按当前契约重新生成并核对，无额外漂移。
- 5008 的前端、后端和 MySQL 最终保持 healthy；后端和 MySQL仍无宿主端口。5002 容器未发生停止、重建或写入。

浏览器验收脚本：`frontend/tests/e2e/goal-10-1-remediation.spec.ts`。隔离夹具：`output/playwright/goal-10-1/fixture.sql`。

## 剩余风险与停止点

1. “核销金额超过本行支付金额”仍待业务确认；现有保护保持不变。
2. Vite 主包仍有超过 500 kB 的既有体积提示，不影响本次正确性验收。
3. Flyway 在 MySQL 8.4 上提示当前版本官方验证到 MySQL 8.1，V1→V15 实际迁移已在三个全新 schema 成功；后续升级 Flyway 时应单独回归迁移。
4. 本次未提交、未 push、未创建 PR。Goal 10.1 到此停止，等待独立复审，不进入后续 Goal。

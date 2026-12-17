# Goal 04 年度预算合同明细、公式与历史兼容设计

## 1. 目标与边界

Goal 04 将预算项目与新版预算合同明细分别建模。新版明细没有月份，可以关联任意授权年度的合同，并保存预算侧的支付状态、支付日期、支付金额、核销金额、核销日期和预算执行备注。

本设计保持现有同源 Session、CSRF、服务端 Permission、DataScope、EditGrant、幂等性、乐观锁、审计、年度关闭保护和整数分金额契约。合同履约事实、预算支付分摊与新版预算合同明细仍是不同业务对象，不互相覆盖或推导。

以下行为明确不在本 Goal 中发生：

- 不把旧月度计划金额解释成新版支付金额。
- 不把项目级旧核销金额猜测拆分到新版合同明细。
- 不删除、重命名或重写旧预算月度表、支付分摊表及其历史数据。
- 不解除现有“四季合计与年度预计不一致”的年度关闭保护。

## 2. 采用方案

采用新增并行模型，而不是就地扩展 `budget_monthly_detail`。

旧表强制预算年度与合同年度相同，并被 `contract_payment_allocation` 引用。就地放宽会同时改变历史外键语义、支付分摊边界和旧导入导出契约。新增 `budget_contract_detail` 可以独立保存预算年度和合同年度，并让旧记录继续按原契约读取。

预算聚合仍以 `budget_project` 为根。新版项目保存请求携带明确的模型版本及完整新版明细集合，服务端在一个事务内锁定项目、引用合同和已有明细，执行权限、版本、公式和停用校验。旧写接口继续服务 legacy 客户端和旧 V2 文件，不与新版请求混用。

## 3. 数据模型

### 3.1 预算项目扩展

新增迁移扩展 `budget_project`，只增加可空字段，不修改 V7 字段：

- `model_version`：`LEGACY` 或 `DETAIL`。迁移前项目为 `LEGACY`，新版新建项目为 `DETAIL`。旧项目只有在请求显式以 `DETAIL` 作为目标模型并提交完整新版合同明细集合时才切换；普通项目字段编辑不会隐式转换或清零历史年度预计。
- `it_category_code`：新增固定字典 `BUDGET_IT_CATEGORY` 的代码，可空。字典值采用 PRD 已确认的七项 IT 分类，普通用户只读。
- `stock_status_code`：`BUDGET_STOCK_STATUS` 字典代码，可空。
- `previous_year_executed_cents`：上一年度已执行金额，可空。
- `project_amount_cents`：独立项目金额，可空，不复用历史 `total_cents`。
- `approval_amount_cents`：立项金额，可空。
- `budget_amount_description`：预算金额说明，可空长文本。
- `fixed_asset_budget_excluding_tax_cents`：固定资产预算金额（不含税），可空。
- `fixed_asset_budget_description`：固定资产预算说明，可空长文本。
- `fixed_asset_executed_cents`：固定资产金额执行金额，可空。
- `remarks`：项目备注，可空长文本。
- `legacy_annual_expected_expenditure_cents`：迁移时复制旧人工年度预计，之后只读。
- `legacy_project_write_off_cents`：迁移时复制旧项目级核销，之后只读。

现有 `business_group_id`、`owner_id` 继续分别承载组别和负责人归属，不新增同义文本字段。资本性项目仍要求项目开始日期与预计验收日期，且开始日期不得晚于验收日期。

`annual_expected_expenditure_cents` 保留为服务端维护的有效年度预计：

- `LEGACY` 项目继续保留迁移前值，避免仅编辑非财务字段时改变历史金额。
- `DETAIL` 项目始终等于 active 新版明细的支付金额之和；客户端不能写入该字段。

### 3.2 新版预算合同明细

新增 `budget_contract_detail`：

- `id`：UUID 主键。
- `budget_fiscal_year`、`budget_project_id`：预算归属年度和项目。
- `contract_fiscal_year`、`contract_id`：合同归属年度和合同引用，两者由服务端锁定合同后确认。
- `payment_status_code`：`BUDGET_PAYMENT_STATUS` 中的 `PAID` 或 `ACCRUED`；新版不接受 `NOT_REQUIRED`。
- `payment_date`：支付日期，可空。
- `payment_amount_cents`：支付金额，非负整数分，可空；公式计算时空值按零。
- `write_off_amount_cents`：核销金额，非负整数分，可空；公式计算时空值按零。
- `write_off_date`：核销日期，可空。
- `execution_remarks`：预算执行备注，可空长文本。
- `active`、`version`、创建/更新审计字段。

数据库外键分别指向 `(budget_fiscal_year, budget_project_id)` 和 `(contract_fiscal_year, contract_id)`，不再要求两个年度相同。索引覆盖项目读取、合同引用影响检查和 active 明细汇总。

数据库不持久化“纳入当年预算金额”。读取时使用精确整数运算计算 `payment_amount_cents - write_off_amount_cents`。核销金额超过本行支付金额时应拒绝还是允许负数属于未裁定财务规则；在规则确认前，该特定输入返回 422 `BUDGET_WRITE_OFF_RULE_PENDING` 且不写入，不把临时保护解释为最终业务规则。支付金额大于或等于核销金额的路径继续实施和验收。

### 3.3 历史关系

旧 `budget_monthly_detail` 及 `contract_payment_allocation` 保持原样。查询模型新增 `legacyMonthlyDetails`，只读返回旧明细的 ID、版本、月份、合同、计划金额和 active 状态。

迁移不生成新版合同明细，不复制旧计划金额到支付金额。旧人工年度预计和旧项目级核销分别复制到项目的 legacy 快照字段。原字段暂时保留，保证旧代码和旧文件在兼容期内可读取；新版写入不接受 legacy 字段。

## 4. API 契约

预算查询保持原路径并采用加法兼容；写入使用两条明确契约：

- `BudgetProjectItem` 新增项目字段、`modelVersion`、`contractDetails`、`legacyAnnualExpectedExpenditureCents`、`legacyProjectWriteOffCents` 和 `legacyMonthlyDetails`。
- `annualExpectedExpenditureCents` 仍在响应中，并在新版写契约中标记为只读公式字段。
- 现有 `/api/v1/budget-years/{year}/projects/batch-save` 和 `BudgetProjectUpsert` 保持 legacy 请求形状，供旧客户端和 V2 导入使用；它拒绝更新已经是 `DETAIL` 的项目。
- 新增 `/api/v1/budget-years/{year}/projects/detail-batch-save`。`BudgetDetailProjectUpsert` 接受明确的 `modelVersion`、项目字段和 `contractDetails`，不接受 `monthlyDetails`、人工年度预计、项目级核销或任何公式字段。
- 新版请求更新 `LEGACY` 项目的普通项目字段时提交 `modelVersion: LEGACY` 并保持历史年度预计；只有显式提交 `modelVersion: DETAIL` 才执行一次性模型转换。
- `BudgetContractDetailUpsert` 接受 ID、字符串版本、合同 ID、合同年度、支付状态/日期/金额、核销金额/日期、备注和 active。
- `BudgetContractDetailItem` 返回合同 ID、合同年度、只读 `includedInAnnualBudgetCents` 以及合同展示状态。只有当前会话仍具有该合同 DataScope 时才返回合同编号和合同名称；否则返回 `contractDisplayStatus: LINKED_BUT_UNAVAILABLE`，编号和名称为空，但不会把已有关联误标成“待匹配”。

合同候选使用已有跨年度 `/api/v1/contracts/options`，预算页面不再调用按预算年度限定的旧候选接口。候选必须经过 `BUDGET_VIEW` 和 DataScope；保存时服务端重新锁定合同，验证请求合同年度与真实合同年度一致、合同 active、非 PENDING 且仍在当前 DataScope 内。预算查询以预算根 DataScope 决定项目可见性，并单独以合同 DataScope 决定关联合同的编号和名称是否可展示，不能因预算可见而扩大合同信息范围。

两条写接口分别拥有独立幂等 Route，不能跨接口重放同一请求。批量限制继续按 100 个聚合根和 5,000 个实际提交的可编辑字段执行。新明细字段加入统一计数器。版本继续以 JSON 字符串表示；明细冲突使整个批次原子回滚并返回 409。

## 5. 保存和公式流程

每次保存按稳定顺序执行：

1. 校验 Session、CSRF、`BUDGET_EDIT`、EditGrant、幂等键、批量限制和预算年度 OPEN。
2. 按合同 ID、合同年度排序并锁定所有引用合同，逐项校验 DataScope 与合同状态。
3. 按项目 ID 排序锁定预算根，校验根版本、旧范围与新范围。
4. 校验固定分类代码、固定 IT 分类、存量状态和资本项目日期。
5. 校验请求模型版本；`LEGACY -> DETAIL` 仅接受显式转换，`DETAIL -> LEGACY` 永久拒绝。
6. 按明细 ID 排序创建、更新或停用明细，校验明细版本；核销超过支付的输入按待确认规则隔离拒绝。
7. 对 `DETAIL` 项目使用整数分求和 active 明细支付金额，并由服务端写入项目年度预计；`LEGACY` 项目保持历史有效值。
8. 更新根版本，写审计记录并返回服务端快照。

客户端提交的任何公式字段都在 JSON 边界被拒绝，而不是被静默忽略。业务草稿仍仅保存在浏览器内存。

### 5.1 不可见既有关联的差量保存

预算查询可能返回 `contractDisplayStatus: LINKED_BUT_UNAVAILABLE`。保存时不能因为当前用户看不到合同展示信息，就阻断对同一预算根其他字段或该预算明细自身金额、日期、备注的修改；也不能借此替换为权限外合同。

服务端按持久化事实计算差量：

- 新明细，或既有明细的 `contractId` / `contractFiscalYear` 任一发生变化时，必须锁定目标合同并重新执行 active、非 PENDING、年度一致和当前 DataScope 校验。
- 既有明细的合同 ID 与合同年度都未变化时，不要求重新获得合同展示权限；服务端仅以持久化明细 ID、所属项目、版本和引用字段确认它确实是未变关联，然后允许保存预算侧字段。
- 客户端的 `contractDisplayStatus`、空合同名称或“信息暂不可用”文本不参与差量判断，也不能改变引用。
- 服务端先做无锁身份预读以收集新增/变更引用并按稳定顺序锁定目标合同，随后锁定预算根和明细再次比较版本及引用；预读与最终锁定之间的变化必须以 409 回滚，不能降级为未授权写入。

验收覆盖：经理仍可见预算 A、但已失去关联合同 C 的 DataScope；只改项目备注和该明细预算执行备注可保存，C 的 ID/年度保持不变；把该行改指向不可见合同 D 返回 403，批次其他改动也不落库。

### 5.2 显式转换前的历史金额留痕

V13 迁移先把现有人工年度预计和项目级核销复制到 legacy 快照。项目仍为 `LEGACY` 时，旧写接口每次修改这两个历史金额，都同步更新对应 legacy 快照；新版写接口以 `modelVersion: LEGACY` 修改普通项目字段时不接收也不改变这些金额。

执行 `LEGACY -> DETAIL` 的事务在覆盖有效年度预计前，必须从锁定的项目行再次复制当前 `annual_expected_expenditure_cents` 和 `write_off_amount_cents` 到 legacy 快照。转换完成后，快照永久只读，年度预计改由新版 active 明细汇总，项目级旧核销不参与逐行公式。审计 before/after 同时保留转换前金额、转换后公式金额和模型版本。

验收覆盖：旧项目人工年度预计 12,345.67 元、项目级核销 890.12 元，显式转换并提交两笔支付合计 30,000.03 元；保存和刷新后年度预计为 30,000.03 元，两个 legacy 金额仍分别为 12,345.67 元和 890.12 元，旧月份与计划金额未改变。

### 5.3 跨年度预算引用阻止合同停用

合同停用影响检查必须把旧 `budget_monthly_detail` 和新 `budget_contract_detail` 的引用一起统计。新表按全局唯一 `contract_id` 检查，不用合同自身年度去限定预算年度，因此 2026 年预算引用 2025 年合同也会阻止停用。

新增或改绑预算明细时对合同根取得共享锁；合同停用继续先对合同根取得排他锁，再读取引用计数。并发结果必须满足二选一：预算引用先提交，则停用返回 409 `CONTRACT_REFERENCED`；停用先提交，则预算保存看到 inactive 合同并拒绝。任何提交顺序都不能留下“停用合同仍被新建预算明细引用”的状态。

验收覆盖：2026 年预算引用 active 的 2025 年合同后，调用 2025 合同停用接口返回 409，影响摘要的预算项目数为 1；并发创建跨年引用和停用时，最终数据库不变量成立。

### 5.4 待确认财务规则

“核销金额超过本行支付金额”单列为待确认项。本 Goal 其余模型、迁移、跨年权限、正常公式、历史兼容和停用保护继续实施。临时 422 只隔离该场景；最终允许负数、限制核销或采用其他口径，需要新的业务确认后再改契约和测试。

## 6. 固定目录和页面行为

费用大类、一级分类和二级分类继续来自 `BUDGET_CATEGORY` 固定目录，所有用户只读。页面只能在目录节点下新增项目，不提供修改或新增分类值的入口。
服务端同时把 `BUDGET_CATEGORY` 和 `BUDGET_IT_CATEGORY` 标记为固定类型；即使具备 `DICTIONARY_MANAGE` 和有效 EditGrant，新增、改名或停用也返回 422 `DICTIONARY_TYPE_READ_ONLY`。未认证和无权限请求仍先按既有安全链返回 401/403。

预算整表按 V21 展示项目字段和逐合同明细：

- 项目级字段纵向合并；合同编号、支付状态、日期、金额、核销和执行备注逐行编辑。
- “项目金额”接入独立字段，不再显示“待接入”，也不会覆盖 `total_cents`。
- “本年度预计支出”和“纳入当年预算金额”只读，并即时用整数分草稿计算；保存刷新后以服务端结果为准。
- 合同选择器同时显示合同年度、编号和名称，允许 2026 年预算选择授权的 2025 年合同。
- 已关联合同当前不可展示时显示“已关联（信息暂不可用）”，不显示为“待匹配”。
- 旧月度明细以明确的“历史月度安排”只读标识展示，不混入新版可编辑明细。

## 7. 关账、报表与导入导出兼容

现有季度不一致保护保留：

- `LEGACY` 项目继续以迁移前人工年度预计与四季合计比较。
- `DETAIL` 项目以服务端明细汇总年度预计与四季合计比较。
- 任一项目不一致仍产生 `BUDGET_QUARTER_TOTAL_MISMATCH` 并阻断关账。

`BUDGET_ANNUAL_EXPECTED` 报表使用项目的有效年度预计字段，因此 legacy 与 detail 项目都按各自明确基线统计。支付分摊报表继续读取旧 `contract_payment_allocation`，不把新版预算侧支付金额冒充合同实付或分摊金额。

导入导出发布新的预算 V3 文件版本。V3 列没有月份，包含模型版本、合同年度和新版明细字段；旧 V2 文件仍按原契约和旧写服务解析到 legacy 模型，不隐式升级财务含义，并拒绝覆盖已经转换为 `DETAIL` 的项目。迁移和导入都不得删除旧文件引用的来源 ID、版本或历史行。

## 8. 迁移与回滚策略

新增 V13 迁移，采用 expand-only：

1. 为 `budget_project` 增加可空扩展字段及 `model_version`。
2. 创建 `budget_contract_detail`、索引、检查约束和外键。
3. 将现有项目标记为 `LEGACY`，复制旧人工年度预计和项目级核销到 legacy 快照。
4. 不更新旧月度明细、不生成新版明细、不改变旧年度预计有效值。

迁移测试从含旧月度、人工年度预计、项目级核销和支付分摊的 V12 夹具升级，逐项对账记录数量、金额、月份、外键和来源 ID。由于生产迁移只增不删，代码回滚后旧 V12 读取路径仍可运行；V13 新表和新列留待未来独立收缩迁移处理，不在同一版本中删除。

## 9. 验证与完成证据

自动化测试至少覆盖：

- 新预算无月份保存，两笔明细的年度预计和逐行核销公式准确。
- 2026 年预算关联授权的 2025 年合同，保存、查询和刷新保持合同年度与引用。
- 权限外、停用、PENDING，或请求 `contractFiscalYear` 与合同真实年度不一致的合同请求被服务端拒绝；预算年度与合同年度不同是合法场景。
- 预算可见但合同不在当前 DataScope 时，读取保留关联状态但不泄露合同编号和名称。
- 不可见既有关联未变时可差量保存预算字段，改绑权限外合同则整批拒绝。
- `LEGACY -> DETAIL` 转换前的人工年度预计和项目级核销在保存、刷新及审计中保持可追溯。
- 2026 年预算引用 2025 年合同后阻止合同停用，并发创建引用与停用仍满足引用完整性。
- 核销超过支付仅返回待确认错误且不写入，不将临时保护表述为最终财务规则。
- 公式字段不能由客户端覆盖，金额只接受规范整数字符串。
- 资本项目日期、固定分类只读、项目字段和版本冲突行为。
- 旧 V12 数据迁移后月份、计划金额、人工年度预计、项目级核销和分摊均可追溯且对账相等。
- legacy 与 detail 两种项目的季度不一致均继续阻断关账。
- OpenAPI、前端类型、后端契约、导入导出版本一致。

浏览器验收通过正常预算页面完成，所有写入使用隔离验收栈。交付包含 V21 同尺寸对照截图、跨年度合同选择与保存回读截图、公式与历史标识截图，以及隔离环境迁移对账记录。开发栈 `http://localhost:5002` 不停止、不重建、不删除服务或卷，也不用于写入和迁移演练。

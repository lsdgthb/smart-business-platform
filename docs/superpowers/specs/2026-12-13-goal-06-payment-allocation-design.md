# Goal 06 真实支付分摊与双向回查设计

## 1. 目标与边界

Goal 06 让经理从合同权威付款和预算合同明细两端查看同一组支付分摊，并在一个共用抽屉中新增、更正或停用分摊。合同履约行继续是实际支付状态、日期和金额的唯一权威来源；预算合同明细只作为分摊目标，不复制或覆盖合同实付。

继续保留同源 Session、CSRF、服务端 Permission、DataScope、EditGrant、幂等、乐观锁、审计、年度关闭保护和整数分金额。金额 API 使用十进制整数字符串，版本使用字符串。业务草稿只放浏览器内存。

以下内容不在本 Goal 中擅自裁定：

- 不把预算“已计提”金额当成现金付款。
- 不限制一条预算目标收到的分摊合计必须小于预算侧支付金额；当前已确认的不变量仅是同一来源的分摊合计不超过权威实付。
- 不改变“核销超过本行预算支付金额”的待确认规则。
- 不按月份、金额或行顺序猜测旧目标与新版目标的对应关系。

## 2. 领域模型与不变量

`contract_execution_line` 中 active、`payment_status = PAID` 且具备实际日期和金额的记录是权威付款。一个权威付款可分摊到多个预算合同明细，一个预算合同明细也可接收同一合同下多个权威付款的分摊。

新版分摊目标必须满足：

- `budget_contract_detail` 和预算项目均 active；
- 项目模型为 `DETAIL`；
- 明细 `payment_status_code = PAID`，`ACCRUED` 明细不得成为现金分摊目标；
- 来源履约行与目标明细引用同一合同；预算年度可与合同年度不同；
- 当前会话同时具备合同来源和预算目标所需的 Permission 与 DataScope。

同一权威付款的全部 active 分摊，包括仍指向历史月度目标的记录，共同参与余额校验：

`待分摊金额 = 权威实付金额 - active 分摊合计`

写事务先锁定合同根和权威付款，再按稳定顺序锁定该来源全部分摊，最后锁定目标预算项目和明细。新增、金额更正、停用、付款金额修改及并发新增都必须保持待分摊金额非负。更正保留分摊 ID，通过字符串版本执行乐观锁；不提供物理删除。

## 3. V14 扩展迁移

`contract_payment_allocation` 新增：

- `budget_contract_detail_id`：当前新版目标，可空，外键指向 `(fiscal_year, budget_contract_detail.id)`；这里的 `fiscal_year` 是预算年度。
- `legacy_monthly_detail_id`：只读来源留痕，可空；迁移时复制旧 `budget_monthly_detail_id`。
- `target_model`：`LEGACY_MONTHLY` 或 `CONTRACT_DETAIL`。

旧 `budget_monthly_detail_id` 改为可空。检查约束保证当前目标二选一：历史目标必须只有 `budget_monthly_detail_id`，新版目标必须只有 `budget_contract_detail_id`。`legacy_monthly_detail_id` 不参与当前目标判断，只记录迁移来源。

迁移先原样复制历史来源 ID，再查找同一预算项目、同一合同且 active 的新版明细。候选恰好一个时，把当前目标切换为该新版明细；零个或多个候选时保留历史目标。分摊 ID、执行行 ID、金额、active、版本、创建/更新人与时间均不改变。应用服务在后续 `LEGACY -> DETAIL` 转换或明细保存后执行相同的唯一匹配，保证 V14 之后发生的显式转换也可安全迁移。

所有读取和余额 SQL 必须同时覆盖两类当前目标。旧 V2 写接口继续创建 `LEGACY_MONTHLY` 分摊；正常新版页面只创建 `CONTRACT_DETAIL` 分摊。

## 4. HTTP 契约

### 4.1 双向查询

- `GET /api/v1/contract-years/{contractYear}/execution-lines/{executionLineId}/payment-allocations`：按权威付款查询来源金额、已分摊、待分摊及全部可见分摊。
- `GET /api/v1/budget-years/{budgetYear}/contract-details/{detailId}/payment-allocations`：按预算合同明细查询收到的分摊，并为每条返回来源付款金额和该来源当前余额。
- `GET /api/v1/contract-years/{contractYear}/execution-lines/{executionLineId}/allocation-targets`：按项目名称、合同编号或合同名称搜索受权新版目标，使用有界 cursor 分页。
- `GET /api/v1/budget-years/{budgetYear}/contract-details/{detailId}/allocation-sources`：返回同一合同下受权、active、已支付的履约行候选，使用有界 cursor 分页。

查询需要 `CONTRACT_VIEW` 与 `BUDGET_VIEW`，并分别重新应用来源合同与目标项目 DataScope。不可见目标不泄露项目名称；余额仍以数据库全部 active 分摊计算，响应明确标识是否存在当前会话不可展开的分摊，避免把局部列表误当成完整合计。

### 4.2 新增与更正

保留 `POST /api/v1/budget-years/{budgetYear}/payment-allocations` 路径。请求通过 `targetModel` 明确选择：

- 新版：`budgetContractDetailId`、`executionLineId`、`allocationAmountCents`、`active`；
- 兼容旧版：`monthlyDetailId`、`executionLineId`、`allocationAmountCents`、`active`。

已有分摊必须同时提交 `id` 和字符串 `version`。来源和当前目标不可通过普通更正改绑；金额与 active 可更正。相同幂等键和相同请求回放同一响应，不重复创建；相同键不同请求返回冲突。响应返回完整分摊视图及来源的最新已分摊和待分摊金额。

OpenAPI 使用互斥的新版／旧版请求结构，不允许同时或都不提供目标。公开契约变化后重新生成前端客户端并执行漂移检查。

## 5. 授权、锁和错误

写入要求 `BUDGET_EDIT`、有效 EditGrant、预算年度 OPEN，以及来源合同和目标预算项目 DataScope。服务端根据目标明细读取真实合同年度，不信任客户端传入合同年度。查询要求 `BUDGET_VIEW` 和 `CONTRACT_VIEW`。

稳定业务错误至少包括：

- `PAYMENT_ALLOCATION_TARGET_NOT_PAID`：目标为已计提或缺少可分摊状态；
- `PAYMENT_ALLOCATION_CONTRACT_MISMATCH`：来源与目标不是同一合同；
- `PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT`：来源 active 分摊合计超过实付；
- `PAYMENT_ALLOCATION_IMMUTABLE_LINK`：普通更正试图改绑来源或目标；
- `PAYMENT_ALLOCATION_NOT_FOUND`：分摊 ID 不属于锁定来源；
- `OPTIMISTIC_LOCK_CONFLICT`：字符串版本过期；
- 既有 Permission、DataScope、EditGrant 和年度关闭错误保持原语义。

## 6. 共用分摊抽屉

新增一个 `PaymentAllocationDrawer`，合同页和预算页只负责提供打开上下文。抽屉展示：来源合同与付款期次、实付日期、实付金额、目标项目与合同明细、本次分摊、已分摊、待分摊、版本和状态。

从合同已支付行打开时，先加载来源视图并搜索目标；从预算已支付明细打开时，先加载目标视图并选择来源。预算已计提明细的入口保持只读说明，不提供创建分摊操作。金额编辑使用元显示、分字符串提交；未知网络结果保留草稿和幂等键，普通校验失败保留草稿，成功后两端重新查询同一服务端事实。

## 7. 迁移与兼容验收

V13 夹具至少包含三类旧分摊：唯一匹配、无新版目标、多个新版目标。升级 V14 后：

- 唯一匹配记录切换到新版目标，同时保留旧月度来源 ID；
- 无匹配和歧义记录继续使用历史目标；
- 三类记录的分摊 ID、来源付款、金额、active、版本和审计时间逐列一致；
- 权威付款状态、日期和金额完全不变；
- 来源余额汇总三类 active 分摊，不因迁移重复或漏算。

## 8. 完成证据

隔离环境建立一条实付 **1,000.00 元**的权威付款，分给甲项目 **600.00 元**、乙项目 **250.00 元**，待分摊 **150.00 元**。刷新后从合同付款端和两个预算明细端查询到相同分摊 ID、版本和金额，合同实付仍为 **1,000.00 元**。

自动化和浏览器还覆盖：部分分摊、更正、停用、网络重试、超额拒绝、已计提目标拒绝、受限范围、两个并发提交、旧目标唯一迁移和歧义不迁移。截图通过正常页面入口生成，使用隔离验收环境，不操作 5002 开发栈。

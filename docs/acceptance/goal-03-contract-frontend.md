# Goal 03 合同履约整表验收

首条支付条款、末条保护、列头筛选和评审修复以 [签收复验记录](goal-03-revision.md) 为准。

2026-12-12 使用经理账号在 [隔离前端](http://127.0.0.1:15023/contract) 操作。独立环境 `sbp-goal03` 仅发布前端到主机。浏览器以 1440 × 900 分别打开 V21 本地原型和实际页面。

## 浏览器与落库结果

| 场景 | 结果 |
| --- | --- |
| 从空表新增合同 | 开启编辑后输入年度、编号和名称，将合同加入整表顶部并保存。最终验收合同为 `G03-2026-007`，组序号为 `8`。 |
| 条款顶部插入和冻结 | 从没有条款的合同连续新增四次，每次加入组首，原条款相对顺序一致。合同序号、合同编号、合同名称在横向滚动中保持可见。“合同付款约定 → 支付条款”显示为双层表头。 |
| 精确金额和状态 | 第二期选择已支付、已计提，录入含税 100,000.00 元、不含税 94,339.62 元，单元格与服务器均返回 5,660.38 元。 |
| 筛选后修改和刷新 | 按正文筛出第二期，改应付至 245,000.25 元。刷新后四条款的标识和次序一致，第二期版本为 `1`，另外三条为 `0`。合同年度列取消勾选后隐藏该组，恢复勾选后回读四条。 |
| 筛选后停用 | 临时增加并保存第五条，筛出该条后删除并保存。落库仅第五条停用，原四条的金额、标识和版本一致。 |
| 引用阻断 | 为已保存合同添加一条隔离预算引用夹具，再从页面点击删除。页面提示预算明细引用，合同保持启用。 |
| 长文本和部门 | 打开第二期正文核对换行与末句。请购部门、费用归口部门均位于累计执行敞口金额之后，分别打开时显示无可选部门的真实空态。 |

前端 lint、类型检查、生产构建和 90 项单元测试通过。构建报告入口包体积提示。

## 修改与后续接入

- 页面、列和行模型、单元格编辑与年度筛选在 [合同功能目录](../../frontend/src/features/contract)。
- 通用整表提供单元格激活和置顶定位，草稿支持新增记录的临时标识替换。对应 [BusinessSheet.vue](../../frontend/src/components/business-sheet/BusinessSheet.vue) 和 [sheetDraft.ts](../../frontend/src/stores/sheetDraft.ts)。
- 页面读取全年度授权分页，列筛选作用于合同和条款显示值，保存按记录归属年度提交。预算后续可复用授权合同候选接口。对应 [contractApi.ts](../../frontend/src/features/contract/contractApi.ts) 和 [OpenAPI](../../api/openapi.yaml#L373)。
- 组织主数据接入后可在两个部门入口提供真实树节点。当前界面显示空态。

## 截图与复验

[V21 与实现同尺寸对照](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/final/v21-and-implementation.png) · [条款组首插入](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/final/03-insert-top.png) · [冻结列与税额](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/final/04-frozen-tax.png) · [部门空态](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/final/06-department-empty.png) · [引用阻断](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/final/07-reference-blocked.png)

[浏览器复验脚本](goal-03-contract-browser.mjs) 的 `main` 模式从空表创建数据。`reference` 模式从已关联一条有效预算明细的合同开始。第四个参数可指定隔离合同编号。

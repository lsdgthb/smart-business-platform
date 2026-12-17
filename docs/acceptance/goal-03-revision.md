# Goal 03 签收复验

2026-12-12 使用 [隔离合同页](http://127.0.0.1:15024/contract) 及独立迁移库执行。仅隔离前端发布宿主端口。

| 复验项 | 实际结果 |
| --- | --- |
| 新条款清空税基 | 含税 100.00 元、不含税 90.00 元保存后得到进项税 10.00 元。清空两项后，草稿、保存响应和浏览器刷新均为空，数据库三列均为 `NULL`。 |
| V11 历史进项税 | 在 V11 植入含税和不含税均为 `NULL`、进项税为 600 分的旧行。升级到 V12 后仅改正文，新旧接口回读均保留 6.00 元历史进项税。 |
| 真实两部门范围 | 仅有 A、B 两部门数据权限的经理在新建表单选中 B。保存、刷新后续写和落库数据均指向 B，请购部门、费用归口部门均为空。归属候选显示实际授权编号的尾缀，部门名称仍依赖组织主数据。 |
| 筛选后新增一次 | 保留正文筛选时点击新增，页面清除挡住新行的筛选，定位新条款并直接打开正文输入。保存后条款数从一条增加到两条。 |
| 两会话编辑同一期 | 两个真实会话分别修改第二期应付。后提交返回 409，面板自动滚动到视口并按条款显示服务器 **265,000.45 元**和本地 **245,000.25 元**。 |
| 首条、末条和列头 | 新建带首条条款，页面阻止删除最后一条。列头支持候选复选、日期区间和合同组排序，默认组序号倒序。实测两组按合同号升序重排，组内条款顺序一致，原顺序可恢复。 |

另用独立负责人范围账号从空表完成四条款回归。首条保存后三次新增均置于组首，第二期编辑后仅该条款变化，筛选后停用第五条并刷新时保留原四条。前端 lint、类型检查、生产构建和 90 项单测通过。

## 修改与复验入口

- 税基变更在前后端分别处理，同步更新保存契约。见 [ContractApplicationService.java](../../backend/src/main/java/com/smartbusiness/platform/contract/application/ContractApplicationService.java)、[contractRows.ts](../../frontend/src/features/contract/contractRows.ts) 和 [OpenAPI](../../api/openapi.yaml)。
- 新建归属、条款定位、冲突对照及列头交互。见 [ContractSheetPage.vue](../../frontend/src/features/contract/ContractSheetPage.vue)、[ContractEditDialog.vue](../../frontend/src/features/contract/ContractEditDialog.vue)、[ContractColumnFilter.vue](../../frontend/src/features/contract/ContractColumnFilter.vue) 和 [ConflictResolutionDrawer.vue](../../frontend/src/components/business-sheet/ConflictResolutionDrawer.vue)。
- [权限夹具](goal-03-revision-fixtures.sql) · [V11 税额夹具](goal-02-review-v11-fixtures.sql) · [后端回归](goal-02-contract-api.mjs) · [浏览器复验](goal-03-contract-browser.mjs)

## 截图

[V21 同尺寸对照](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/review/regression/v21-and-implementation.png) · [选择 B 归属](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/review/01-scope-b.png) · [末条删除受阻](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/review/02-last-clause.png) · [筛选后新增](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/review/03-filtered-add.png) · [清税基刷新](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/review/04-tax-cleared.png) · [日期区间](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/review/05-date-interval.png) · [条款冲突](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/review/06-clause-conflict.png) · [候选值和排序](/C:/Users/44275/.codex/visualizations/2026/12/10/01a26015-fc0f-7763-91cc-6da48e6552eb/goal-03-contract/review/07-group-sort.png)

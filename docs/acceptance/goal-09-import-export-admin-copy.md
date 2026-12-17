# Goal 09 新版整表导入导出与基础管理业务文案验收

## 交付结果

- 预算、合同默认下载和导出 V3 可回导工作簿；显式 V2 继续使用冻结的历史契约。预算 V2 金额按万元精确换算，V3 金额按元处理，不能混读。
- 合同 V3 按支付条款逐行导出和聚合回导，根记录、条款稳定标识、字符串版本、日期、状态和金额均保留；确认写入继续经过 Session、CSRF、Permission、DataScope、EditGrant、幂等、乐观锁、审计和年度保护。
- 业务阅读整表与可回导工作簿分开。阅读整表使用中文表头、元金额和业务字段，不携带导入信封、内部 ID 或版本，因此不能误作导入模板。
- 预算、合同和导入管理页均提供正常页面入口，用户不需要手工输入接口地址。
- 导入预览、错误报告、年度管理和字典管理使用中文业务文案；固定预算分类只读，不提供新增、改名、停用入口。
- 预算 V2 预览的一至四季度、计提、本年预算和核销金额明确显示“万元，历史格式”；预算 V3 和合同 V3 显示“元”。
- 经营概览补充为 2024–2028 五年中文指标对比，不显示口径来源、权限范围、技术编码或访问说明；金额显示千分位和两位小数。

V21 只在预算、合同整表绘制“导出当前表”，没有独立导入管理页。本 Goal 沿用 Goal 03/05 已验收的同尺寸整表布局，仅在既有页面工具栏增加“导出业务整表”和“导出可回导工作簿”，没有另造不在原型中的整表结构。

## 页面与数据验收

隔离环境为 `http://127.0.0.1:5005`，Compose 项目为 `sbp-goal09`。只有前端映射到宿主机；后端和 MySQL 均无宿主端口。5002–5004 未停止、重建或写入。

### 合同 V3 往返

- 从正常页面导出、上传、预检并确认一份三期合同。
- 三期应付金额分别为 `100,000.01`、`245,000.25`、`330,000.03` 元，合同总价为 `675,000.29` 元。
- 确认后合同根和三条款版本均从字符串 `0` 递增为 `1`；根 ID、条款 ID、日期、状态和金额保持原值。
- 对同一确认请求重放相同幂等键，接口返回 200，根和条款版本没有再次递增。
- 导入任务：`62e60e8f-3c2a-46cf-883d-564d496463f0`；确认幂等键：`508f29a4-66d9-4345-a81d-13213a259efa`。

### 预算 V2 万元兼容

- 通过正常页面上传历史预算 V2 文件，输入 `12.3456 万元`。
- 确认后入库为 `12,345,600` 分，即 `123,456.00 元`；未按 V3 将旧数值误解释为元。
- 新项目 ID：`1c3c2c15-fa74-4301-86a6-11112c13c80a`。
- 该项目加入后，2026 年领导概览年度预计由基础夹具 `232,000.00 元`变为 `355,456.00 元`，与回导金额相差 `123,456.00 元`，浏览器断言按此真实对账值验收。

### 错误零入库与限域导出

- 使用不存在的预算分类预检失败；错误 CSV 为中文表头 `行号,字段,问题说明`，第 4 行说明为“未通过现有年度、字典、合同、范围或编辑授权校验。”
- 失败任务对应的预算项目业务表计数为 0，没有部分写入。
- 有限范围账号导出的预算业务整表只含授权部门 5 个项目。
- 有限范围账号导出的合同业务整表只含授权范围 2 份合同、4 条条款；三期合同逐条显示，未泄露范围外名称或子行。
- 使用 typed spreadsheet reader 重新打开两个下载文件，预算表头和 5 条记录、合同表头和 4 条条款均可读；业务文件内没有内部 ID/version 列。

## 主要修改文件

### 后端、契约与测试

- `backend/src/main/java/com/smartbusiness/platform/importexport/ImportTemplate.java`
- `backend/src/main/java/com/smartbusiness/platform/importexport/ImportBusinessCopy.java`
- `backend/src/main/java/com/smartbusiness/platform/importexport/ImportService.java`
- `backend/src/main/java/com/smartbusiness/platform/importexport/ExportService.java`
- `backend/src/main/java/com/smartbusiness/platform/importexport/XlsxCodec.java`
- `backend/src/main/java/com/smartbusiness/platform/importexport/api/ImportExportController.java`
- `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportDomainIT.java`
- `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportIT.java`
- `backend/src/test/java/com/smartbusiness/platform/importexport/ImportTemplateTest.java`
- `backend/src/main/java/com/smartbusiness/platform/e2e/E2eFixtureInitializer.java`
- `api/openapi.yaml`
- `frontend/src/api/generated/**`

### 前端、文档与验收

- `frontend/src/features/admin/ImportJobsPage.vue`
- `frontend/src/features/admin/ImportPreviewDialog.vue`
- `frontend/src/features/admin/ImportPreviewDialog.spec.ts`
- `frontend/src/features/admin/YearManagementPage.vue`
- `frontend/src/features/admin/DictionaryManagementPage.vue`
- `frontend/src/features/budget/BudgetSheetPage.vue`
- `frontend/src/features/contract/ContractSheetPage.vue`
- `frontend/src/features/overview/OverviewPage.vue`
- `frontend/src/features/overview/overviewViewModel.ts`
- `frontend/tests/e2e/leadership-overview-preview.spec.ts`
- `docs/architecture/import-export.md`
- `docs/superpowers/specs/2026-12-14-goal-09-import-export-admin-copy-design.md`
- `docs/superpowers/plans/2026-12-14-goal-09-import-export-admin-copy.md`

## 实际验证

- 后端聚焦测试：`ImportExportDomainIT` 21/21、`ImportExportIT` 12/12、`ImportTemplateTest` 1/1、`McpOpenApiContractTest` 4/4，共 38/38 通过。
- 上述后端测试在 5005 的隔离 MySQL 网络中使用独立 schema 从空库执行 V1→V14 迁移；测试结束后已删除该 schema 和临时数据库账号，未操作业务库和卷。
- 前端完整单测：27 个文件，125/125 通过。
- `pnpm generate-api`：通过，客户端由当前 OpenAPI 重新生成。
- `pnpm typecheck`：通过。
- `pnpm lint`：通过。
- `pnpm build`：通过；只有既有的大 chunk 提示。
- Playwright 隔离预览：2/2 通过，覆盖领导五年中文概览和预算表中文夹具/乱码回归。
- `http://127.0.0.1:5005`：HTTP 200。

## 截图与文件证据

- `output/playwright/goal-09/import-entry.png`
- `output/playwright/goal-09/budget-v2-preview.png`
- `output/playwright/goal-09/contract-v3-preview.png`
- `output/playwright/goal-09/contract-v3-confirmed.png`
- `output/playwright/goal-09/import-error-preview.png`
- `output/playwright/goal-09/year-management.png`
- `output/playwright/goal-09/fixed-budget-categories.png`
- `output/playwright/goal-09/overview-leadership-1440x900.png`
- `output/playwright/goal-09/overview-leadership-full.png`
- `output/playwright/goal-09/budget-sheet-chinese-fixtures-1440x900.png`
- `output/playwright/goal-09/invalid-import-errors.csv`
- `output/playwright/goal-09/restricted-budget-business-export.xlsx`
- `output/playwright/goal-09/restricted-contract-business-export.xlsx`

## 未解决事项

- “核销金额超过本行支付金额”的财务规则仍待业务确认。本 Goal 未新增、放宽或绕过现有校验，其余导入导出与中文化工作不受影响。
- 隔离验收环境 `http://127.0.0.1:5005` 暂时保留供用户检查；其中只含 Goal 09 夹具与验收数据。

## 后续可依赖接口与组件

- `GET /api/v1/import-export/templates/{module}?version=2|3`：默认 V3、显式 V2 历史模板。
- `GET /api/v1/import-export/budget-years/{year}/export?version=2|3`：预算可回导工作簿。
- `GET /api/v1/import-export/contract-years/{year}/export?version=2|3`：合同可回导工作簿。
- `GET /api/v1/business-exports/budget-years/{year}`：中文预算业务整表。
- `GET /api/v1/business-exports/contract-years/{year}`：中文合同业务整表。
- `ImportPreviewDialog.vue`：V2/V3 单位和中文字段预览。
- `ImportJobsPage.vue`：模板、可回导导出、预检、错误下载和幂等确认正常入口。

# 版本化 XLSX 导入与导出

## 迁移裁定

导入导出追踪表使用 `V10__create_import_export_tracking.sql`。`V8__create_business_incident.sql` 和 `V9__create_api_client_data_scope.sql` 是既有已占用迁移，绝不可重写、改名或修改。

## 版本模板与受控回导契约

可回导工作簿仅支持一个名为“导入数据”的工作表。前三行依次为 `SMART_BUSINESS_IMPORT` 标识、`module/version/unit` 元数据及精确列名；之后才是数据行。未知版本、缺少信封或列名不匹配的工作簿会被拒绝。

| 模块版本 | 金额单位 | 小数限制 |
| --- | --- | --- |
| `BUDGET V2` | 万元 | 最多 6 位小数，且必须恰好转换为分 |
| `BUDGET V3` | 元 | 最多 2 位小数，且必须恰好转换为分 |
| `CONTRACT V2/V3` | 元 | 最多 2 位小数，且必须恰好转换为分 |

预算 V2 继续使用月份和万元，列顺序永久冻结；预算 V3 使用元和无月份逐合同明细。合同 V2 只含历史根字段；合同 V3 按支付条款逐行，包含 V21 主字段、条款正文、条款级财务字段和根/条款 `id/version`。预算与合同省略版本时均下载 V3，显式 `version=2` 才进入旧格式。

每一对稳定标识必须完整：根或子行的 ID/version 同时为空时创建；同时存在时由既有领域更新命令处理；只提供其中一项时预检拒绝。更新仍须通过原有年度、DataScope、EditGrant、不可变字段、字典和乐观锁规则。预算同一根 `sourceId` 的多行会组合为一个项目；合同 V3 同一根按 `sourceId` 或新合同的规范化编号组合。合同 V3 使用条款账本保存路径，保留迁移前根财务事实和不可见旧实付/进项税。单个任务最多确认 100 个根聚合，并向领域服务报告准确的可编辑字段数量。

## 业务阅读整表

`/api/v1/business-exports/budget-years/{year}` 和 `/api/v1/business-exports/contract-years/{year}` 输出中文业务整表。预算逐合同明细并包含公式结果，合同逐支付条款；金额为元并保留两位小数。阅读整表不含导入标识、内部 ID 或版本，不能上传回导。两个端点与可回导导出一样通过应用服务查询，因此 Permission 和 DataScope 同样生效。

## 状态和事务

1. 上传检查 MIME、10 MiB 上限、ZIP 签名、ZIP 膨胀/条目数、单工作表、10,000 个 XLSX 行和 100 个可确认根聚合。
2. 解析结果仅写入 `import_staging_row`；原始上传字节不持久化。任务保存 SHA-256、操作者、模块、模板版本与状态。
3. 预检在持有 `import_job` 行锁时构造领域命令，并在独立且必定回滚的事务中调用原有预算/合同应用服务。年度、字典、合同、数据范围、编辑授权、乐观锁和领域规则均由原服务执行。
4. 任何错误令任务为 `INVALID`，确认端点拒绝它，且不会改动业务表。
5. `CONFIRMED` 是不可逆终态。验证和确认共享同一任务行锁；原 confirmation key 可安全重放，其他 key 不得改写确认结果。
6. `VALIDATED` 任务确认时调用相同领域服务；所有分段批次加入一个外层事务，任何一段失败即整体回滚。

## API

- `POST /api/v1/import-jobs?module={BUDGET|CONTRACT}&year={year}`：multipart `file` 上传至暂存。
- `POST /api/v1/import-jobs/{id}/validate`：执行回滚预检。
- `GET /api/v1/import-jobs/{id}`、`/preview`、`/errors`：状态、影响预览和 CSV 错误报告。
- `POST /api/v1/import-jobs/{id}/confirm`：要求 `Idempotency-Key`，只确认 `VALIDATED` 任务；同 key 重放已确认结果。
- `GET /api/v1/import-export/templates/{module}?version=2|3`：下载版本模板，默认 V3。
- `GET /api/v1/import-export/budget-years/{year}/export?version=2|3` 与 `/contract-years/{year}/export?version=2|3`：在当前请求的 DataScope 授权上下文中查询，并输出可受控回导的工作簿。
- `GET /api/v1/business-exports/budget-years/{year}` 与 `/contract-years/{year}`：输出面向阅读、不可回导的中文业务整表。

## 防护与资源边界

Apache POI 的 SAX/XSSFReader 用于导入，SXSSF 用于导出。解析阶段拒绝公式单元格，禁止外部 XML 实体，启用 POI `ZipSecureFile` 限制，并提前流式累计 ZIP 解压大小。导出全部使用文本单元格；任何以 `=`, `+`, `-`, `@` 开头的内容均加 apostrophe 前缀，导入仅撤销该协议添加的前缀，防止 spreadsheet formula injection 且允许自导出回导。金额通过 `MoneyCents.parse` 转换，绝不作静默舍入。

导出分页取得授权数据后立即写入 SXSSF，不累积业务行列表或成品字节数组。工作簿先生成到随机受控临时文件，再由 `StreamingResponseBody` 复制到 HTTP 响应；复制结束或失败后删除文件并释放并发租约。每次导出最多 9,997 条数据行、最多生成两分钟，进程最多同时生成或传输两份导出；超过行数、时间或并发边界会返回受控错误而不是无限占用资源。

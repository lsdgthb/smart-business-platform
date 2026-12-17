# Goal 08 经营异常、规则预警与源记录联动验收

## 交付结果

- 人工异常列表改为服务端真实总数和稳定分页，计数与数据页使用相同年度、筛选和 DataScope。
- 状态、类型、严重度、年度状态、金额和错误提示均使用中文业务文案；页面不显示稳定 code、SQL 或权限技术字段。
- 经理可通过正常页面将异常从登记更新为处理中并最终解决；措施、跟进、结果和解决日期刷新后保留。
- 领导从列表直接打开只读详情，没有保存入口。
- 人工异常与自动预警独立分区；自动预警仅实现已确认的“季度计划合计与年度预计不一致”。
- 预警返回年度预计、季度合计和差额的分整数字符串，页面按元显示千分位和两位小数。
- 预警可进入预算整表并定位对应项目；浏览器返回后保留年度、分区、筛选和页码。
- 无规则结果、检查成功无预警、检查失败分别显示，不互相伪装。

V21 与 PRD V1.0 没有绘制异常页面，因此本 Goal 没有伪造原型同尺寸对照。视觉沿用平台经营账簿样式，业务规则只采用 Goal 描述和已批准季度合计规则。

## 主要修改文件

### 后端与契约

- `backend/src/main/java/com/smartbusiness/platform/incident/api/BusinessIncidentController.java`
- `backend/src/main/java/com/smartbusiness/platform/incident/application/IncidentApplicationService.java`
- `backend/src/main/java/com/smartbusiness/platform/incident/application/IncidentPage.java`
- `backend/src/main/java/com/smartbusiness/platform/incident/application/IncidentWarning.java`
- `backend/src/main/java/com/smartbusiness/platform/incident/application/IncidentWarningPage.java`
- `backend/src/main/java/com/smartbusiness/platform/incident/infrastructure/BusinessIncidentRepository.java`
- `backend/src/test/java/com/smartbusiness/platform/incident/BusinessIncidentIT.java`
- `backend/src/main/java/com/smartbusiness/platform/e2e/E2eFixtureInitializer.java`
- `backend/src/test/java/com/smartbusiness/platform/e2e/E2eFixtureInitializerTest.java`
- `api/openapi.yaml`
- `frontend/src/api/generated/**`

### 前端与验收

- `frontend/src/features/incident/incidentApi.ts`
- `frontend/src/features/incident/incidentViewModel.ts`
- `frontend/src/features/incident/IncidentListPage.vue`
- `frontend/src/features/incident/IncidentDetailDrawer.vue`
- `frontend/src/features/incident/IncidentListPage.spec.ts`
- `frontend/src/features/budget/BudgetSheetPage.vue`
- `frontend/tests/e2e/goal-08-incidents-warnings.spec.ts`
- `docs/superpowers/specs/2026-12-14-goal-08-incidents-warnings-design.md`
- `docs/superpowers/plans/2026-12-14-goal-08-incidents-warnings.md`

## 实际验证

- 前端完整单测：26 个文件，121/121 通过。
- 前端 `pnpm typecheck`：通过。
- 前端 `pnpm lint`：通过。
- 前端生产构建：通过；仅保留既有大 chunk 提示。
- 后端主代码及全部测试源码编译：通过。
- `E2eFixtureInitializerTest`：2/2 通过。
- `McpOpenApiContractTest`：4/4 通过。
- Goal 08 Playwright：3/3 通过。
- 实际 HTTP 分页：`pageSize=1` 时返回 1 条、真实 `total > 1` 且 `hasNext=true`。
- 隔离环境从空库执行 V1→V14 迁移并启动成功；只暴露前端 `127.0.0.1:5004`，后端和 MySQL 无宿主端口。
- `http://127.0.0.1:5002`、`5003`、`5004` 均返回 200；未停止或重建 5002/5003。

`BusinessIncidentIT` 新增了分页和预警集成契约，但当前 Windows 主机没有本地 JDK，Linux Maven 容器无法让 Testcontainers 识别 Docker Desktop 的 Windows 管道，因此本次未把该类作为可执行绿灯声明。相同行为已在真实隔离 MySQL、后端和浏览器 HTTP 链路中验证。

## 截图

- `output/playwright/goal-08/manager-resolved-incident.png`
- `output/playwright/goal-08/leader-read-only-detail.png`
- `output/playwright/goal-08/restricted-warning.png`
- `output/playwright/goal-08/no-rule-results.png`
- `output/playwright/goal-08/no-warnings.png`
- `output/playwright/goal-08/warning-check-failed.png`

## 未解决事项

- “核销金额超过本行支付金额”的规则仍待业务确认，本 Goal 未修改。
- 未增加合同到期、延期支付等没有批准的预警规则。
- 隔离验收环境 `http://127.0.0.1:5004` 暂时保留供检查；其数据仅为 Goal 08 夹具和验收记录。

## 后续可依赖接口与组件

- `GET /api/v1/incidents`：`items/page/pageSize/total/hasNext`。
- `GET /api/v1/incident-warnings`：唯一批准规则、真实分页和 `RESULTS/NO_WARNINGS/NO_RULE_RESULTS`。
- `IncidentDetailDrawer.vue`：领导只读异常详情。
- `/budget?year=<year>&projectId=<id>&from=incidents`：预算项目定位入口。
- URL 状态：`year/section/status/type/severity/incidentPage/warningPage`。

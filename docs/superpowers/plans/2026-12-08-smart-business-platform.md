# 数智经营数据平台 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 从零交付前后端分离、可审计、可与应玄work安全联调的经营数据平台。

**Architecture:** 后端采用 Spring Boot 模块化单体，按 IAM、字典/年度、合同、预算、异常事项、报表、导入导出和 MCP Adapter 分隔领域边界；MySQL 8 是唯一业务事实源。Vue SPA 通过同源 Session + CSRF 访问版本化 REST API，使用 AG Grid Community 实现整表；MCP 仅调用受限报表应用服务，永远不接受 SQL。

**Tech Stack:** Java 21、Spring Boot 3、Spring Security、Spring Session JDBC、MyBatis、Flyway、MySQL 8、JUnit 5、Testcontainers、Vue 3、TypeScript、Vite、Element Plus、Pinia、TanStack Vue Query、AG Grid Community、Vitest、Playwright、Apache POI、Docker Compose、Nginx。

**Spec:** `docs/superpowers/specs/2026-12-08-smart-business-platform-design.md`

## Global Constraints

- 金额：数据库使用分的 `BIGINT`；API 返回十进制字符串；预算输入/导出单位万元、合同及支付单位元；超出分精度必须拒绝。
- 业务日期用 `DATE`，系统时间 UTC；页面以 `Asia/Shanghai` 解释业务年度。
- 所有业务写入由服务端执行权限、数据范围、编辑授权、乐观锁、幂等和审计；前端隐藏按钮不是授权。
- 使用本地账号但必须为 OIDC/SSO 留出适配接口；不得使用默认生产管理员密码。
- 数据和草稿不得以 `localStorage` 或前端硬编码密码持久化。
- 合同履约行是实际支付唯一权威；支付分摊总额不得超过履约行实际支付；禁止按关联关系重复汇总。
- 预算的分类 5/6/7 可无二级分类；其他有二级字典的一级分类必须选择二级。
- 季度/年度差异日常保存为警告、年度关闭时阻断；未定义公式的财务字段人工录入并审计。
- AG Grid 仅使用 Community 许可包；不得引入 `ag-grid-enterprise` 或依赖其剪贴板能力。
- 模型、浏览器与 MCP Adapter 均不得直接连接数据库或执行任意 SQL；Query DSL 必须白名单化。
- 禁止写入真实密钥；`.env.example` 仅含无敏感占位符；不提交、不推送，除非用户单独要求。
- 本计划按测试先行执行：每个功能先写失败测试，再实现最小功能，最后运行对应测试和静态检查。

## Review Focus

1. **金额精度与单位边界：** 0.000001 万元必须精确转为 1 分；超出单位允许精度不可静默四舍五入（Task 3、Task 14）。
2. **跨年度和停用合同：** 新建预算安排必须拒绝跨年度或停用合同，历史关联仍能只读展示（Task 8、Task 10）。
3. **并发/幂等：** 两个编辑者保存同一版本时只能有一个成功；网络重试不得重复写入（Task 5、Task 9）。
4. **数据权限全通路：** 筛选候选、导出、指标与 MCP 的结果必须与详情查询相同受限，不能仅隐藏前端（Task 6、Task 13）。
5. **支付多项目分摊：** 分摊超过履约行支付金额或跨年度分摊必须拒绝，报表不得重复统计（Task 8、Task 12）。

---

## 文件结构

| 路径 | 职责 |
|---|---|
| `api/openapi.yaml` | API 契约的唯一事实源；生成前端客户端与服务端 API 边界。 |
| `backend/pom.xml` | Java 依赖、测试与格式/质量插件。 |
| `backend/src/main/java/com/smartbusiness/platform/**` | 模块化单体业务代码。 |
| `backend/src/main/resources/db/migration/**` | 仅追加的 Flyway 结构与种子数据。 |
| `backend/src/test/java/com/smartbusiness/platform/**` | 单元、集成、权限、并发与契约测试。 |
| `frontend/src/api/generated/**` | OpenAPI 生成，禁止人工编辑。 |
| `frontend/src/features/**` | 页面级预算、合同、异常、概览和管理功能。 |
| `frontend/src/components/business-sheet/**` | 可复用的整表编辑、粘贴、冲突与筛选组件。 |
| `frontend/src/utils/money.ts` | 精确单位转换和输入校验。 |
| `frontend/tests/e2e/**` | Playwright 端到端验收。 |
| `compose.yaml`、`infra/nginx/default.conf` | 本地完整环境与同源代理。 |
| `docs/architecture/**`、`docs/adr/**` | 数据口径、系统边界和不可逆技术决策。 |

---

### Task 1: 初始化可运行的单仓库骨架

**Files:**
- Create: `.gitignore`, `.env.example`, `README.md`, `compose.yaml`, `infra/nginx/default.conf`, `.github/workflows/ci.yml`
- Create: `backend/pom.xml`, `backend/mvnw`, `backend/mvnw.cmd`, `backend/src/main/java/com/smartbusiness/platform/PlatformApplication.java`, `backend/src/main/resources/application.yml`
- Create: `frontend/package.json`, `frontend/vite.config.ts`, `frontend/tsconfig.json`, `frontend/src/main.ts`, `frontend/src/App.vue`
- Create: `docs/architecture/system-context.md`, `docs/adr/0001-modular-monolith.md`
- Test: `backend/src/test/java/com/smartbusiness/platform/PlatformApplicationTest.java`, `frontend/src/App.spec.ts`

**Interfaces:**
- Consumes: 设计说明中的技术栈与安全约束。
- Produces: 后续任务可使用的 Maven/Spring Boot、pnpm/Vite、Compose 与 CI 命令；`GET /actuator/health`。

- [ ] **Step 1: 写后端启动和健康检查的失败测试**

```java
@SpringBootTest
class PlatformApplicationTest {
  @Test void contextLoads() { }
}
```

- [ ] **Step 2: 运行后端测试确认失败**

Run: `./backend/mvnw test -Dtest=PlatformApplicationTest`
Expected: FAIL，因为 Maven 工程和应用入口尚不存在。

- [ ] **Step 3: 创建 Java 21/Spring Boot 3 的最小应用和测试依赖**

在 `PlatformApplication.java` 声明 `@SpringBootApplication`；`pom.xml` 固定 Java 21、Spring Boot、Actuator、JUnit 5、AssertJ 和 Maven Wrapper。`application.yml` 仅使用环境变量占位符，不写入凭据。

- [ ] **Step 4: 写前端根组件的失败测试并创建 Vite/Vue 骨架**

```ts
it('renders the platform shell', () => {
  expect(mount(App).get('[data-testid="app-shell"]').text()).toContain('数智经营平台')
})
```

- [ ] **Step 5: 创建本地环境和工程文档**

Compose 提供 MySQL 8.4、后端、前端/Nginx 健康检查；`.env.example` 只放变量名和占位值。README 说明启动、停止、测试以及“无默认生产密码”。CI 至少执行后端测试、前端 lint/typecheck/test、OpenAPI 漂移、依赖/Secret/许可证扫描的占位工作流。

- [ ] **Step 6: 运行骨架验证**

Run: `./backend/mvnw test && corepack pnpm --dir frontend run test && docker compose config`
Expected: PASS，且 `docker compose config` 不输出实际密钥。

### Task 2: 定义 OpenAPI 与统一错误模型

**Files:**
- Create: `api/openapi.yaml`
- Create: `backend/src/main/java/com/smartbusiness/platform/common/api/ApiProblem.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/common/api/ApiExceptionHandler.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/common/api/RequestIdFilter.java`
- Create: `backend/src/test/java/com/smartbusiness/platform/common/api/ApiExceptionHandlerTest.java`
- Create: `frontend/openapi.config.ts`

**Interfaces:**
- Consumes: Task 1 启动应用。
- Produces: `ApiProblem(code, requestId, fieldErrors, conflicts)`；所有后续 Controller 使用 `/api/v1` 与 RFC 9457 响应。

- [ ] **Step 1: 为校验错误和请求 ID 写失败测试**

```java
@Test void returnsProblemDetailWithRequestIdAndFieldErrors() throws Exception {
  mockMvc.perform(post("/api/v1/test-validation"))
    .andExpect(status().isUnprocessableEntity())
    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
    .andExpect(jsonPath("$.requestId").isNotEmpty());
}
```

- [ ] **Step 2: 实现 `RequestIdFilter` 与 `ApiExceptionHandler`**

`RequestIdFilter#doFilterInternal` 接受安全格式 `X-Request-Id` 或生成 UUID；`ApiExceptionHandler` 将 Bean Validation、未认证、未授权、乐观锁和业务异常转换为 `ProblemDetail`，不泄漏 SQL/堆栈。

- [ ] **Step 3: 编写并冻结 `api/openapi.yaml` 的首批通用 schema**

定义 `ApiProblem`、分页游标、金额字符串、版本、筛选表达式、登录/会话 schema；配置生成前端客户端到 `frontend/src/api/generated/`。

- [ ] **Step 4: 运行契约与错误模型验证**

Run: `./backend/mvnw test -Dtest=ApiExceptionHandlerTest && corepack pnpm --dir frontend run generate-api && git diff --exit-code -- frontend/src/api/generated`
Expected: PASS；仅在生成结果因契约变更而应更新时才有差异。

### Task 3: 实现金额、时间和通用领域值对象

**Files:**
- Create: `backend/src/main/java/com/smartbusiness/platform/common/money/MoneyCents.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/common/money/MoneyUnit.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/common/time/BusinessClock.java`
- Create: `backend/src/test/java/com/smartbusiness/platform/common/money/MoneyCentsTest.java`
- Create: `frontend/src/utils/money.ts`, `frontend/src/utils/money.spec.ts`

**Interfaces:**
- Consumes: Task 2 的金额 JSON schema。
- Produces: Java `MoneyCents.parse(String, MoneyUnit): MoneyCents`；TypeScript `parseToCents(value: string, unit: 'yuan' | 'wan'): bigint` 和 `formatCents(cents: bigint, unit)`。

- [ ] **Step 1: 写金额转换失败测试**

```java
@Test void parsesOneMicroWanAsOneCent() {
  assertThat(MoneyCents.parse("0.000001", MoneyUnit.WAN).value()).isEqualTo(1L);
}
@Test void rejectsFractionSmallerThanCent() {
  assertThatThrownBy(() -> MoneyCents.parse("0.001", MoneyUnit.YUAN))
    .isInstanceOf(IllegalArgumentException.class);
}
```

- [ ] **Step 2: 实现不可变 `MoneyCents`**

只接受十进制字符串，用 `BigDecimal` 以 `RoundingMode.UNNECESSARY` 转换；范围、负数和单位精度都由值对象校验。API 序列化为字符串，不以浮点 number 暴露。

- [ ] **Step 3: 为前端 BigInt 转换写镜像测试并实现**

覆盖万元/元、零、负数拒绝、逗号分隔符拒绝、超过精度拒绝和格式化；不得把 `bigint` 转为 `number`。

- [ ] **Step 4: 运行精度测试**

Run: `./backend/mvnw test -Dtest=MoneyCentsTest && corepack pnpm --dir frontend run test -- money.spec.ts`
Expected: PASS。

### Task 4: 建立 Flyway、审计、幂等与乐观锁基础设施

**Files:**
- Create: `backend/src/main/resources/db/migration/V1__create_platform_foundation.sql`
- Create: `backend/src/main/java/com/smartbusiness/platform/common/audit/AuditEvent.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/common/audit/AuditWriter.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/common/idempotency/IdempotencyService.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/common/concurrency/VersionedEntity.java`
- Create: `backend/src/test/java/com/smartbusiness/platform/common/PlatformFoundationIT.java`

**Interfaces:**
- Consumes: Task 1 MySQL Compose/Testcontainers、Task 3 金额。
- Produces: `AuditWriter.record(AuditCommand)`；`IdempotencyService.execute(Actor, Route, Key, RequestHash, Supplier<Result>)`；所有业务根的 `version` 更新模式。

- [ ] **Step 1: 为迁移、幂等重放和重复 Key 写集成失败测试**

测试从空 MySQL 执行迁移；同调用者/路径/Key/Hash 第二次返回原结果；同 Key 不同 Hash 抛 `IDEMPOTENCY_KEY_REUSED`。

- [ ] **Step 2: 创建 V1 基础表和 Flyway 配置**

建立 `audit_event`、`idempotency_record`、请求关联字段及必要索引。禁用生产 `clean`；审计 JSON 不存密码、Cookie、CSRF 或完整 Key。

- [ ] **Step 3: 实现事务内的 `AuditWriter` 和 `IdempotencyService`**

幂等记录以调用者、route、key 唯一；写入前比对 Hash；业务变更和审计必须处于同一事务。

- [ ] **Step 4: 运行基础设施集成测试**

Run: `./backend/mvnw test -Dtest=PlatformFoundationIT`
Expected: PASS，测试容器为 MySQL 8.4。

### Task 5: 实现 IAM、会话、编辑授权和数据范围

**Files:**
- Create: `backend/src/main/resources/db/migration/V2__create_iam_and_sessions.sql`
- Create: `backend/src/main/java/com/smartbusiness/platform/iam/**`
- Create: `backend/src/main/java/com/smartbusiness/platform/security/SecurityConfiguration.java`
- Create: `backend/src/test/java/com/smartbusiness/platform/iam/IamSecurityIT.java`
- Create: `frontend/src/stores/auth.ts`, `frontend/src/features/auth/LoginPage.vue`

**Interfaces:**
- Consumes: Task 2 错误模型、Task 4 审计/幂等。
- Produces: `DataScopeContext`；`@RequirePermission(String)`；`EditGrantService.grant(UserId, Password)`；`GET /api/v1/auth/me`。

- [ ] **Step 1: 写权限、数据范围与编辑授权的失败测试**

覆盖：未登录返回 `AUTH_REQUIRED`；经理无法读取其他部门；有 `BUDGET_EDIT` 但无短时编辑授权的写入返回 `EDIT_GRANT_REQUIRED`；授权过期后同样拒绝。

- [ ] **Step 2: 创建 IAM、Session 和数据范围迁移**

建立用户、角色、权限、用户角色、角色权限、范围、API Client/Key 和 Spring Session JDBC 表；Key 仅保存前缀、哈希、状态、到期、最后使用时间。

- [ ] **Step 3: 实现 Spring Security 与本地身份服务**

密码使用 BCrypt/Argon2；会话 Cookie 为 HttpOnly/Secure/SameSite；实现登录、登出、当前用户、管理员授权的部门/业务组/本人范围和一次性初始化管理员命令。定义但不启用 `OidcIdentityProvider` 适配点。

- [ ] **Step 4: 实现编辑授权与审计**

`POST /api/v1/auth/edit-grant` 重新验证密码，默认 30 分钟；写操作通过统一 AOP/Filter 检查 permission、scope 和 grant；授予、撤销、失败均审计和限流。

- [ ] **Step 5: 创建登录页和前端身份 store**

`auth.ts` 只缓存非敏感当前用户与权限；页面通过 Cookie 会话登录，不写 Token 到浏览器存储。

- [ ] **Step 6: 运行 IAM 验证**

Run: `./backend/mvnw test -Dtest=IamSecurityIT && corepack pnpm --dir frontend run test`
Expected: PASS，且直接调用受保护 API 无法越权。

### Task 6: 实现年度、字典及关闭校验

**Files:**
- Create: `backend/src/main/resources/db/migration/V3__create_year_and_dictionary.sql`
- Create: `backend/src/main/resources/db/migration/V4__seed_prd_dictionary_values.sql`
- Create: `backend/src/main/java/com/smartbusiness/platform/year/**`
- Create: `backend/src/main/java/com/smartbusiness/platform/dictionary/**`
- Create: `backend/src/test/java/com/smartbusiness/platform/dictionary/DictionaryYearIT.java`
- Create: `frontend/src/features/admin/YearManagementPage.vue`, `frontend/src/features/admin/DictionaryManagementPage.vue`

**Interfaces:**
- Consumes: Task 5 的权限和数据范围。
- Produces: `DictionaryResolver.requireActive(code, type, year)`；`FiscalYearService.assertWritable(year)`；`FiscalYearClosingCheck` 扩展点。

- [ ] **Step 1: 写字典父子关系、停用历史值和年度关闭的失败测试**

断言：二级分类不可属于错误一级；停用项仍可被历史记录读取、不可新建选择；关闭年阻断写入；关闭前注册的校验器可返回结构化问题。

- [ ] **Step 2: 创建年度和字典迁移与 PRD 种子数据**

种子保留 PRD 原始文字、大小写与分隔符；一级 5/6/7 不创建虚构二级；字典涵盖预算、合同、异常的明确枚举。

- [ ] **Step 3: 实现查询、管理员维护和关闭扩展点**

普通用户只能读活跃项和已引用的停用项；管理员可新增、改标签、停用。`FiscalYearClosingCheck` 返回可展示错误列表，供预算差异检查接入。

- [ ] **Step 4: 实现管理前端与验证**

页面仅向有 `YEAR_MANAGE`/`DICTIONARY_MANAGE` 权限显示；运行 `DictionaryYearIT`、前端单测和生成 OpenAPI 客户端。

### Task 7: 合同与履约行垂直切片

**Files:**
- Create: `backend/src/main/resources/db/migration/V5__create_contract_domain.sql`
- Create: `backend/src/main/java/com/smartbusiness/platform/contract/{api,application,domain,infrastructure}/**`
- Create: `backend/src/test/java/com/smartbusiness/platform/contract/ContractServiceIT.java`
- Create: `frontend/src/features/contract/{ContractSheetPage.vue,contractColumns.ts,contractApi.ts}`
- Create: `frontend/src/features/contract/ContractSheetPage.spec.ts`

**Interfaces:**
- Consumes: Task 3 金额、Task 5 权限、Task 6 年度/字典。
- Produces: `ContractApplicationService.batchSave(ContractBatchSaveCommand, Actor)`；`ContractOption`；`ContractExecutionLine`；`POST /api/v1/contract-years/{year}/sheet/query|batch-save|filter-values`。

- [ ] **Step 1: 写合同领域失败测试**

覆盖合同编号规范值全局唯一、普通更新拒绝修改编号、合同名称必填、任意数量履约行、支付状态仅 `PAID/UNPAID`、已支付行需日期/金额、税额三字段关系、关闭年度和停用限制。

- [ ] **Step 2: 建立合同迁移与 MyBatis Mapper**

创建 `contract` 和 `contract_execution_line`，包括年度/状态/到期/编号索引、版本、审计字段和 `RESTRICT` 外键。编号规范化由应用服务而非数据库函数决定并测试。

- [ ] **Step 3: 实现聚合查询、筛选候选和 batch-save**

查询仅接受白名单列与操作符；以合同为游标分页边界；保存以稳定顺序锁定聚合并使用乐观锁。停用 API 返回引用计数（Task 10 接入预算引用后启用最终阻断）。

- [ ] **Step 4: 写合同整表页面的失败组件测试并实现**

测试年度切换、冻结编号/名称、可变履约子行、采购/监管父表头与子列独立筛选。实现 AG Grid Community 列定义，禁止任何 Enterprise import。

- [ ] **Step 5: 运行合同验证**

Run: `./backend/mvnw test -Dtest=ContractServiceIT && corepack pnpm --dir frontend run test -- ContractSheetPage.spec.ts`
Expected: PASS。

### Task 8: 建立预算、同年度关联与实际支付分摊

**Files:**
- Create: `backend/src/main/resources/db/migration/V6__create_budget_and_payment_allocation.sql`
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/{api,application,domain,infrastructure}/**`
- Create: `backend/src/main/java/com/smartbusiness/platform/contract/application/PaymentAllocationService.java`
- Create: `backend/src/test/java/com/smartbusiness/platform/budget/BudgetPaymentAllocationIT.java`

**Interfaces:**
- Consumes: Task 6 分类/关闭接口、Task 7 `ContractApplicationService` 与履约行。
- Produces: `BudgetApplicationService.batchSave(...)`；`PaymentAllocationService.allocate(...)`；`GET /api/v1/contract-years/{year}/options`；预算项目支付只读汇总。

- [ ] **Step 1: 写预算与分摊失败集成测试**

必须覆盖：同一项目同月多安排成功；跨年度/停用合同拒绝；5/6/7 二级为空成功，其余缺二级失败；资本性缺日期失败；超出履约实际支付的分摊失败；跨年度分摊失败；一个合同支付被多个项目正确分摊且汇总不重复。

- [ ] **Step 2: 创建预算和分摊表迁移**

创建 `budget_project`、`budget_monthly_detail`、`contract_payment_allocation`，保留预算财务人工字段、版本、状态和组合年度约束。预算明细不再存权威实际支付状态/日期/金额。

- [ ] **Step 3: 实现预算规则与年度关闭检查器**

`BudgetValidationService` 校验分类、资本性日期、同年度合同。季度差异以警告随保存响应返回；`BudgetQuarterClosingCheck` 在关闭年度时枚举不一致项目并阻断。

- [ ] **Step 4: 实现支付分摊事务服务**

只允许向已支付履约行分摊；在一条事务中锁定履约行与分摊行，校验新旧分摊总和 `<= paymentAmountCents`，记录审计并返回剩余未分摊额。

- [ ] **Step 5: 实现预算聚合查询/保存和合同候选 API**

项目为分页边界；合同候选只能返回当前年度 active 合同；预算详情读取支付分摊的只读实际支付，不从预算表重复计算。

- [ ] **Step 6: 运行预算和分摊集成测试**

Run: `./backend/mvnw test -Dtest=BudgetPaymentAllocationIT`
Expected: PASS。

### Task 9: 建立整表草稿、粘贴、冲突与保存体验

**Files:**
- Create: `frontend/src/components/business-sheet/{BusinessSheet.vue,SheetToolbar.vue,SheetStatusBar.vue,ColumnFilterPopover.vue,ConflictResolutionDrawer.vue,PasteValidationDrawer.vue}`
- Create: `frontend/src/components/business-sheet/useGridClipboard.ts`
- Create: `frontend/src/stores/sheetDraft.ts`
- Create: `frontend/src/features/budget/{BudgetSheetPage.vue,budgetColumns.ts,BudgetSheetPage.spec.ts}`
- Modify: `frontend/src/features/contract/ContractSheetPage.vue`
- Create: `frontend/src/components/business-sheet/useGridClipboard.spec.ts`

**Interfaces:**
- Consumes: Task 7/8 API Client schema。
- Produces: `useSheetDraft<T>()`、`parseAndValidateTsv(...)`、`BusinessSheet` 的 `save`/`discard`/`conflict` 事件；前端保存请求携带版本与 Idempotency-Key。

- [ ] **Step 1: 写 TSV 粘贴失败测试**

覆盖 5,000 单元格上限、只读单元格、非法金额/日期/字典、跨年度合同、合并字段非首行粘贴；任何错误均不应产生部分草稿修改。

- [ ] **Step 2: 实现内存草稿和精确单元格编辑器**

`useSheetDraft` 保持服务器基线、变更集、校验结果和版本；禁止 `localStorage`/IndexedDB。金额单元格使用 Task 3 的 bigint 转换，字典和合同选择器使用服务端候选。

- [ ] **Step 3: 实现 `parseAndValidateTsv`**

从当前焦点单元格映射 TSV；先转换所有单元格、收集行列错误，全部成功才以一个 action 写入草稿；错误抽屉定位原 Excel 行/列和业务字段。

- [ ] **Step 4: 写 409 冲突与幂等保存的失败组件测试**

断言 409 后草稿保留且抽屉展示“服务器当前值/本地值”；相同请求重试重用 Idempotency-Key；保存成功使用服务端 ID/version 刷新基线。

- [ ] **Step 5: 实现预算整表并复用公共壳层改造合同页**

预算冻结四个业务列（费用大类、一级、二级、项目名称）；实际支付列只读且来源为分摊；财务人工字段明确标识。合同页复用工具栏、状态栏、过滤和冲突能力。

- [ ] **Step 6: 运行前端整表测试**

Run: `corepack pnpm --dir frontend run test -- useGridClipboard.spec.ts BudgetSheetPage.spec.ts && corepack pnpm --dir frontend run typecheck`
Expected: PASS。

### Task 10: 完成引用保护、停用与批量保存并发契约

**Files:**
- Modify: `backend/src/main/java/com/smartbusiness/platform/contract/application/ContractApplicationService.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetApplicationService.java`
- Create: `backend/src/test/java/com/smartbusiness/platform/contract/ContractReferenceConcurrencyIT.java`
- Modify: `api/openapi.yaml`

**Interfaces:**
- Consumes: Task 4 幂等/审计、Task 7/8 聚合服务。
- Produces: `OPTIMISTIC_LOCK_CONFLICT` 和 `CONTRACT_REFERENCED` 规范响应；批量保存全成全败。

- [ ] **Step 1: 写并发、幂等和引用保护失败测试**

使用两个事务/HTTP 客户端提交相同版本，仅一个成功且另一个返回 409 当前快照；同一 Key 的重试不重复写入；合同有预算安排或支付分摊时停用需要明确确认/影响信息，物理删除 API 不存在。

- [ ] **Step 2: 实现统一版本谓词和批量事务边界**

所有修改 SQL 包含 `id` 和 `version`；子行变更提升聚合版本；100 聚合/5,000 单元格上限由 API 层拒绝；保存依稳定 ID 排序锁定降低死锁。

- [ ] **Step 3: 实现合同引用保护与审计补全**

停用服务查询预算安排、分摊与异常关联（Task 11 接入后扩展）；API 返回影响摘要，禁止物理删除；写入/失败均记录审计。

- [ ] **Step 4: 运行并发契约测试**

Run: `./backend/mvnw test -Dtest=ContractReferenceConcurrencyIT`
Expected: PASS。

### Task 11: 实现经营异常事项与领导只读查看

**Files:**
- Create: `backend/src/main/resources/db/migration/V7__create_business_incident.sql`
- Create: `backend/src/main/java/com/smartbusiness/platform/incident/**`
- Create: `backend/src/test/java/com/smartbusiness/platform/incident/BusinessIncidentIT.java`
- Create: `frontend/src/features/incident/{IncidentListPage.vue,IncidentEditorDrawer.vue,IncidentListPage.spec.ts}`
- Modify: `backend/src/main/java/com/smartbusiness/platform/contract/application/ContractApplicationService.java`

**Interfaces:**
- Consumes: Task 5 data scope、Task 6 字典、Task 7/8 stable IDs。
- Produces: `IncidentApplicationService.create/update/query`；`POST /api/v1/incidents`；合同/预算引用影响中包含异常计数。

- [ ] **Step 1: 写异常台账失败测试**

覆盖经理只能写授权范围、领导只能读、类型/严重度/状态必须是活跃字典值、同一异常可关联多个预算项目/合同、关闭状态需解决时间。

- [ ] **Step 2: 创建异常与关联表迁移**

创建 `business_incident`、`incident_budget_project`、`incident_contract` 以及按年度/状态/严重度/发生日的索引；引用采用 RESTRICT。

- [ ] **Step 3: 实现应用服务、审计和 API**

实现创建、更新、停用、授权查询和详情；简单状态转换写在领域对象中，不增加审批流。返回关联资源的安全摘要。

- [ ] **Step 4: 实现列表与编辑抽屉**

支持年度、状态、类型、严重度筛选，选择预算/合同时只呈现当前用户可见资源；领导页面只读。

- [ ] **Step 5: 运行异常事项验证**

Run: `./backend/mvnw test -Dtest=BusinessIncidentIT && corepack pnpm --dir frontend run test -- IncidentListPage.spec.ts`
Expected: PASS。

### Task 12: 实现经营概览、指标注册表和受限 Query DSL

**Files:**
- Create: `backend/src/main/java/com/smartbusiness/platform/reporting/{api,application,domain,infrastructure}/**`
- Create: `backend/src/test/java/com/smartbusiness/platform/reporting/MetricQueryIT.java`
- Create: `docs/architecture/reporting-metrics.md`
- Create: `frontend/src/features/overview/{OverviewPage.vue,MetricDetailDrawer.vue,OverviewPage.spec.ts}`
- Create: `frontend/src/features/overview/charts/{MonthlyPaidLineChart.vue,CategoryAmountBarChart.vue}`

**Interfaces:**
- Consumes: Task 7/8/11 领域数据与 Task 5 `DataScopeContext`。
- Produces: `MetricRegistry`、`MetricQueryService.query(RestrictedMetricQuery, DataScopeContext)`；`GET /api/v1/reporting/overview`、`POST /api/v1/reporting/query`、`POST /api/v1/reporting/details/query`。

- [ ] **Step 1: 写指标与 DSL 的失败集成测试**

拒绝未登记指标、任意字段/操作符、过大 limit、SQL 片段和越权维度；验证实际支付只汇总履约行、预算项目实际支付只汇总分摊；响应包含单位、口径、来源、截至时间和权限摘要。

- [ ] **Step 2: 实现显式 `MetricRegistry` 和查询编译器**

登记预算年度预计、季度计划、合同总价、应付、计提、已支付、敞口、异常预计影响；每项声明允许维度/筛选、来源、口径版本。查询只生成预定义 SQL 计划和绑定参数，绝不拼接客户端字段。

- [ ] **Step 3: 实现概览和明细回查 API**

`overview` 返回可信 KPI、月度支付序列、分类金额和每项的口径元数据；明细回查重新应用相同 data scope。

- [ ] **Step 4: 写并实现概览前端与图表组件**

组件测试验证每个 KPI 显示单位/口径/范围/截至时间及明细入口；条形图和折线图提供 tooltip、键盘可达摘要和等价表格。

- [ ] **Step 5: 验证图表与报表**

Run: `./backend/mvnw test -Dtest=MetricQueryIT && corepack pnpm --dir frontend run test -- OverviewPage.spec.ts`
Expected: PASS。完成视觉颜色后运行 `node <dataviz-skill>/scripts/validate_palette.js`，并保留验证输出。

### Task 13: 实现应玄work MCP Adapter 与服务账号

**Files:**
- Create: `backend/src/main/java/com/smartbusiness/platform/integration/mcp/**`
- Create: `backend/src/test/java/com/smartbusiness/platform/integration/mcp/BusinessMcpIT.java`
- Create: `docs/architecture/yingxuan-work-integration.md`
- Modify: `api/openapi.yaml`

**Interfaces:**
- Consumes: Task 5 API Client/scope、Task 12 `MetricQueryService`。
- Produces: `POST /mcp/v1/business-platform`；工具 `business_metrics_catalog`、`business_metrics_query`、`business_records_query`、`business_record_get`。

- [ ] **Step 1: 写 MCP JSON-RPC 失败契约测试**

使用真实 HTTP 覆盖：无 Bearer 返回 401；`initialize` 返回协议能力；`tools/list` 仅返回授权工具；未知工具/参数返回 JSON-RPC 错误；`tools/call` 的成功/错误均在 `result.content[0].text` 写可解析 JSON 并正确设置 `isError`；未映射 scope 默认拒绝。

- [ ] **Step 2: 实现 API Client、scope 和 Bearer 认证**

复用 IAM 的哈希 Key；只接受 `Authorization: Bearer`，支持到期、撤销、最后使用时间、数据范围和 per-client 限流；不可使用 query 参数 Key。

- [ ] **Step 3: 实现 MCP Controller 与 Tool Adapter**

定义工具 schema；所有工具只委托 `MetricQueryService` 或受限记录查询，不读取 Mapper、不接受 SQL、表名或调用者自报身份。把工具调用、查询 hash、耗时、返回数和结果状态审计。

- [ ] **Step 4: 编写应玄work联调文档**

说明 remote MCP URL、环境变量、Bearer 配置、预期的 `tools/list` 与 `tools/call` 响应；明确本期不修改 `D:\yingxuan-work`。

- [ ] **Step 5: 运行 MCP 契约验证**

Run: `./backend/mvnw test -Dtest=BusinessMcpIT`
Expected: PASS，且测试证明未授权/越权工具不可调用。

### Task 14: 实现版本化 XLSX 导入、导出与预检

**Files:**
- Create: `backend/src/main/resources/db/migration/V8__create_import_export_tracking.sql`
- Create: `backend/src/main/java/com/smartbusiness/platform/importexport/**`
- Create: `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportIT.java`
- Create: `frontend/src/features/admin/{ImportJobsPage.vue,ImportPreviewDialog.vue}`
- Create: `docs/architecture/import-export.md`

**Interfaces:**
- Consumes: Task 3 金额、Task 6 字典/年度、Task 7/8 应用服务、Task 4 幂等。
- Produces: `ImportService.upload/validate/confirm`；`ExportService.exportBudget/exportContracts`；版本化模板下载接口。

- [ ] **Step 1: 写导入导出失败测试**

覆盖：模板版本/单位错配、Excel 公式单元格、精度溢出、未知字典、跨年度/停用合同、重复编号、压缩炸弹/行数上限；错误任务不改业务表；确认重试幂等；导出不能包含越权记录且文本不发生公式注入。

- [ ] **Step 2: 创建导入任务、暂存和错误表迁移**

保存操作者、模块、模板版本、文件 SHA-256、状态、错误摘要和确认幂等信息；不把原始文件长期作为默认保留物。

- [ ] **Step 3: 实现流式模板、解析、校验和确认**

用 Apache POI 流式读取/写入；解析只进入暂存，调用同一领域校验；预检返回行列级错误和影响预览；确认按模块/年度 transaction 执行。

- [ ] **Step 4: 实现权限内导出和前端任务页**

导出表头显式标明预算万元或合同元；稳定 ID/version 供受控回导；前端轮询任务状态、展示错误下载/预览/确认。

- [ ] **Step 5: 运行导入导出验证**

Run: `./backend/mvnw test -Dtest=ImportExportIT`
Expected: PASS。

### Task 15: 完成导航、路由、可访问性与端到端验收

**Files:**
- Create: `frontend/src/app/{router.ts,AppLayout.vue,permission.ts}`
- Create: `frontend/src/features/admin/{UserRoleManagementPage.vue,AuditPage.vue}`
- Create: `frontend/tests/e2e/{auth.spec.ts,budget-contract.spec.ts,concurrency.spec.ts,permissions.spec.ts,mcp.spec.ts}`
- Create: `frontend/playwright.config.ts`
- Modify: `README.md`, `compose.yaml`, `.github/workflows/ci.yml`

**Interfaces:**
- Consumes: Tasks 5-14 的页面和 API。
- Produces: 完整按权限导航、Playwright 验收套件、可部署的 Compose/CI 交付。

- [ ] **Step 1: 写路由权限和未保存离开提示失败测试**

验证领导看不到写入/字典管理入口；经理刷新/切换年度时若有草稿得到保存或放弃提示；路由守卫不能替代 API 授权。

- [ ] **Step 2: 实现应用布局与权限路由**

导航为经营概览、预算、合同、异常事项、管理；管理下按权限显示年度、字典、用户角色、审计、导入任务。全局错误页面展示 requestId，非生产环境也不打印敏感细节。

- [ ] **Step 3: 编写 Playwright 核心场景**

场景包括：
- 不同角色登录、菜单与 API 权限一致；
- 预算批量粘贴后显式保存、刷新后持久化；
- 同年度合同选择与停用后历史显示；
- 两浏览器上下文造成 409 并保留草稿；
- 导出不超数据范围；
- 键盘完成关键单元格编辑；
- 使用 `@axe-core/playwright` 检查主要页面；
- 用受限服务账号完成 MCP 初始化、列表和查询。

- [ ] **Step 4: 加入 CI、性能基线与运行文档**

CI 顺序：格式/编译、JUnit/Testcontainers、Flyway 空库、前端 lint/typecheck/Vitest、OpenAPI 生成漂移、Compose Playwright、依赖/许可证/Secret/镜像扫描、SBOM。README 记录启动、初始化、导入导出、迁移、备份恢复和应玄work联调。

- [ ] **Step 5: 运行完整验证**

Run:
```bash
./backend/mvnw verify
corepack pnpm --dir frontend install --frozen-lockfile
corepack pnpm --dir frontend run lint
corepack pnpm --dir frontend run typecheck
corepack pnpm --dir frontend run test
corepack pnpm --dir frontend run test:e2e
docker compose config
docker compose up --build
```
Expected: 所有命令通过；应用可打开并完成 E2E；无默认密钥、无 Enterprise 表格依赖、无未审计写接口。

---

## 自检结果

- **规格覆盖：** IAM/年度字典（Tasks 5-6）、合同与支付（7-8）、预算（8-10）、异常（11）、概览/Query DSL（12）、MCP（13）、导入导出（14）、交付与验收（15）均有实现任务。
- **类型一致性：** 金额跨层始终为 `MoneyCents`/`bigint`/十进制字符串；实际支付只从 `contract_execution_line` 进入 `contract_payment_allocation`；所有查询以 `DataScopeContext` 传递。
- **Review Focus 覆盖：** 五项高风险输入均已在对应任务中写明失败测试。
- **范围约束：** 不创建采购、外部填报、AI UI、RAG/NL2SQL 或审批工作流；MCP 仅实现安全工具协议和指标/记录查询。

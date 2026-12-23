# Goal 13 用户账号管理与报表权限配置验收记录

验收日期：2026-12-19；增量复验：2026-12-22。

本 Goal 将“管理 → 用户角色”占位页替换为真实用户管理能力。实现和写入验收使用独立 Compose 项目 `sbp-goal13`，仅前端暴露 `http://127.0.0.1:5013`；后端和 MySQL 未暴露宿主端口。5002、5008 环境未停止、重建或写入，未访问 `D:\yingxuan-work\`。

## 验收结论

管理员现在可以分页查询、新增、编辑、重置密码和逻辑删除普通用户，并按预算填报表、合同履约表、异常事项、经营概览分别配置查看／编辑权限。普通用户看不到管理菜单，服务端也拒绝其直接访问管理 API。新增普通用户固定使用 `ALL` DataScope；历史有限范围账号的既有范围没有被迁移或编辑扩大。

写操作继续要求同源 Session、CSRF、`IAM_ADMIN`、`PLATFORM_ADMIN` 角色、`ALL` DataScope 和 EditGrant，同时保留幂等、乐观锁、审计、BCrypt 及会话撤销。密码和密码哈希不进入响应、日志、审计或幂等记录。

2026-12-22 增量整改增加了页面“退出登录”入口，并按确认口径取消新增用户和重置密码的最小长度限制：密码仍为必填、两次输入必须一致、后端只保存 BCrypt 哈希，并保留 1024 字符技术上限。5013 隔离预览管理员已设为 `admin`，显示名为“平台管理员”；登录、退出以及退出后 `/auth/me` 返回 401 已实际回读。

同一增量为合同履约表“请购部门／费用归口部门”增加固定 50 项候选值。页面从服务端候选接口取值，服务端拒绝新写入未知部门 UUID；没有改动的历史未知关联仍按差量保存规则保留。

## 实现范围

### 用户管理页面

- `/admin/users` 提供账号／姓名字面搜索、重置、服务端分页（默认 20 条）和灰色边框用户表格。
- 新增弹窗只提供账号、姓名、密码、确认密码、固定“普通用户”角色和报表权限矩阵；没有部门、业务组、负责人或数据范围字段。
- 编辑弹窗只允许修改姓名和报表权限；账号只读，密码使用独立重置入口。
- 权限矩阵支持查看／编辑全选；编辑自动勾选查看，取消查看自动取消编辑；经营概览仅可查看；至少保留一项查看权限。
- 管理员行可见但不可编辑、重置或删除。普通用户删除使用二次确认，后端逻辑停用并立即撤销原 Session。

### 服务端权限模型

- `PLATFORM_ADMIN` 是用户管理能力的固定管理员角色；残留 `IAM_ADMIN` 权限码的普通用户也不能进入管理页或调用用户管理服务。
- `PLATFORM_USER` 是本期新增普通用户的固定角色；前端和接口均不提供管理员角色选择。
- `OVERVIEW_VIEW` 是经营概览独立权限；概览 API 先检查该权限，各指标及下钻仍按来源报表权限和 DataScope 过滤。
- 用户级报表权限档案覆盖角色中的七个报表权限，不影响其他管理权限；历史普通账号迁移时快照现有有效权限，原 DataScope 行保持不变。
- 更新和删除使用字符串版本做乐观锁。创建、更新、重置密码和删除均使用幂等键；包含路径用户 ID 的请求摘要防止相同请求体跨用户误回放。

## 数据库变更

新增迁移 `V17__create_user_report_permissions.sql`：

1. 为 `iam_user` 新增 `version BIGINT NOT NULL DEFAULT 0`。
2. 新增 `user_report_permission_profile`，标识启用用户级报表权限的账号。
3. 新增 `user_report_permission`，按用户保存授权的报表权限。
4. 新增 `PLATFORM_USER` 角色和 `OVERVIEW_VIEW` 权限，并给 `PLATFORM_ADMIN` 授权经营概览。
5. 对历史非管理员的有效预算、合同、异常权限做一次快照；已有任一报表查看权限的历史账号兼容获得经营概览查看权限。
6. 不修改 `user_data_scope`，不把历史有限范围账号改成 `ALL`。

真实 MySQL 已验证空库 V1→V17 和既有 V16→V17。2026-12-22 新增 `V18__create_contract_department_options.sql`，以稳定 UUID 和原始顺序播种 50 项合同部门候选；空库 V1→V18 迁移测试核对数量、首项“国开行”和末项“集团公司”。5013 隔离验收库最终 Flyway 版本为 18、`success=1`。

## 接口清单

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| `GET` | `/api/v1/admin/users` | 账号／姓名字面搜索和服务端分页。 |
| `POST` | `/api/v1/admin/users` | 创建固定普通用户和 `ALL` DataScope。 |
| `PATCH` | `/api/v1/admin/users/{userId}` | 修改姓名及报表权限，使用字符串版本。 |
| `POST` | `/api/v1/admin/users/{userId}/reset-password` | BCrypt 重置密码并撤销该账号全部 Session。 |
| `DELETE` | `/api/v1/admin/users/{userId}` | 逻辑停用普通用户并撤销 Session。 |
| `GET` | `/api/v1/contracts/department-options` | 返回请购部门／费用归口部门固定候选。 |

OpenAPI 与生成客户端已同步。重新执行 `pnpm run generate-api` 前后四个生成文件 SHA-256 完全一致，没有生成漂移。

## 22 项验收结果

| 编号 | 结果 | 证据 |
| --- | --- | --- |
| 01 | 通过 | 管理员通过正常导航打开真实用户列表；截图 01。 |
| 02 | 通过 | 浏览器新建三种权限组合的普通用户，列表立即刷新；截图 02。 |
| 03 | 通过 | 新账号使用管理员设置的密码成功登录；生命周期集成测试同步覆盖。 |
| 04 | 通过 | 普通用户整个管理菜单隐藏；截图 06–08 和 `AppLayout.spec.ts`。 |
| 05 | 通过 | 普通用户直接访问管理页面被路由门禁拦截，直接访问管理 API 返回拒绝；服务测试还覆盖残留 `IAM_ADMIN` 的普通用户。 |
| 06 | 通过 | 预算只读账号仅显示预算填报；截图 06。验收后因独立测试需要另外开启了概览查看，预算权限本身未变化。 |
| 07 | 通过 | 合同查看＋编辑账号可进入现有 EditGrant 流程并编辑合同；截图 08。 |
| 08 | 通过 | 仅异常查看不具备 `INCIDENT_EDIT`，服务端拒绝新增、修改和删除。 |
| 09 | 通过 | `OVERVIEW_VIEW` 可独立开启和取消；导航、页面和 API 均使用独立门禁。 |
| 10 | 通过 | 概览控制器及指标集成测试证明未授权来源不会通过概览下钻泄露。 |
| 11 | 通过 | 权限矩阵的查看全选、编辑全选和依赖联动通过组件测试与浏览器创建验收。 |
| 12 | 通过 | 浏览器修改姓名与权限，刷新后回读“预算与概览只读用户”、`BUDGET_VIEW,OVERVIEW_VIEW`、version=`1`；截图 03。 |
| 13 | 通过 | 权限修改即时刷新 principal；收回编辑权限后原会话写入被服务端拒绝。 |
| 14 | 通过 | 编辑预算账号后，全部报表只读账号权限仍为四项查看权限；数据库回读无串改。 |
| 15 | 通过 | 重置密码后旧密码和旧 Session 失效，新密码登录成功；截图 04。 |
| 16 | 通过 | 删除合同编辑账号后旧 Session 失效、账号无法再登录；截图 05。 |
| 17 | 通过 | 删除只把账号置为 `DISABLED`、version=`2`，未物理删除用户或历史业务、审计记录。 |
| 18 | 通过 | 重复账号创建返回 `USERNAME_EXISTS`；真实 MySQL 集成测试覆盖。 |
| 19 | 通过 | 管理员行无操作按钮；服务端拒绝修改、重置或删除管理员。 |
| 20 | 通过 | 页面和请求模型均不存在部门、业务组、负责人、数据范围配置；截图 02、03。 |
| 21 | 通过 | 前端不提供角色选择；服务端固定 `PLATFORM_USER`，并拒绝提交管理权限或通过残留管理权限进入用户管理。 |
| 22 | 通过 | V16→V17 迁移测试核对历史角色权限快照且 DataScope 原样保留；管理员初始化兼容测试通过。 |

## 浏览器与数据库证据

八张截图均已回读为 1440×900，且不显示密码：

1. [管理员用户管理列表](../../output/playwright/goal-13/01-admin-user-list-1440x900.png)
2. [新增用户弹窗](../../output/playwright/goal-13/02-create-user-dialog-1440x900.png)
3. [编辑用户及权限配置](../../output/playwright/goal-13/03-edit-user-permissions-1440x900.png)
4. [重置密码弹窗](../../output/playwright/goal-13/04-reset-password-dialog-1440x900.png)
5. [删除用户确认弹窗](../../output/playwright/goal-13/05-delete-user-confirmation-1440x900.png)
6. [普通用户预算只读界面](../../output/playwright/goal-13/06-ordinary-budget-view-only-1440x900.png)
7. [普通用户全部报表只读界面](../../output/playwright/goal-13/07-ordinary-all-reports-view-1440x900.png)
8. [普通用户合同编辑界面](../../output/playwright/goal-13/08-ordinary-contract-edit-1440x900.png)

隔离库最终回读：

| 账号 | 状态／版本／范围 | 报表权限 |
| --- | --- | --- |
| `goal13_all_view` | `ACTIVE` / `0` / `ALL` | `BUDGET_VIEW, CONTRACT_VIEW, INCIDENT_VIEW, OVERVIEW_VIEW` |
| `goal13_budget_view` | `ACTIVE` / `1` / `ALL` | `BUDGET_VIEW, OVERVIEW_VIEW` |
| `goal13_contract_edit` | `DISABLED` / `2` / `ALL` | `CONTRACT_VIEW, CONTRACT_EDIT` |

审计回读至少包括 `USER_CREATED=3`、`USER_PASSWORD_RESET=1`、`USER_DELETED=1`、`EDIT_GRANT=2`、`LOGIN=7` 和 `AUTH_REQUIRED=7`。删除账号的权限、范围及历史审计仍留在库中。

## 修改文件

数据库、后端和契约：

- `backend/src/main/resources/db/migration/V17__create_user_report_permissions.sql`
- `backend/src/main/resources/db/migration/V18__create_contract_department_options.sql`
- `backend/src/main/java/com/smartbusiness/platform/iam/admin/*`
- `backend/src/main/java/com/smartbusiness/platform/iam/IamUserRepository.java`
- `backend/src/main/java/com/smartbusiness/platform/iam/IamAdminInitializer.java`
- `backend/src/main/java/com/smartbusiness/platform/reporting/api/ReportingController.java`
- `backend/src/main/java/com/smartbusiness/platform/e2e/E2eFixtureInitializer.java`
- `backend/src/main/java/com/smartbusiness/platform/contract/api/ContractDepartmentOptionsController.java`
- `backend/src/main/java/com/smartbusiness/platform/contract/application/{ContractDepartmentOption.java,ContractDepartmentOptionService.java,ContractApplicationService.java}`
- `backend/src/main/java/com/smartbusiness/platform/contract/infrastructure/ContractDepartmentOptionMapper.java`
- `api/openapi.yaml`

前端：

- `frontend/src/features/admin/UserRoleManagementPage.vue`
- `frontend/src/features/admin/userManagementApi.ts`
- `frontend/src/app/AppLayout.vue`
- `frontend/src/app/permission.ts`
- `frontend/src/features/contract/{ContractSheetPage.vue,ContractEditDialog.vue,contractApi.ts,contractColumns.ts,contractRows.ts}`
- `frontend/src/api/generated/{index.ts,sdk.gen.ts,types.gen.ts}`

测试：

- `backend/src/test/java/com/smartbusiness/platform/iam/UserManagementIT.java`
- `backend/src/test/java/com/smartbusiness/platform/iam/UserManagementMigrationIT.java`
- `backend/src/test/java/com/smartbusiness/platform/iam/admin/*Test.java`
- `backend/src/test/java/com/smartbusiness/platform/reporting/{ReportingControllerTest.java,MetricQueryIT.java}`
- `backend/src/test/java/com/smartbusiness/platform/iam/{IamAdminInitializerIT.java,IamAdminInitializerTest.java,IamUserRepositoryTest.java,PlatformAdminPermissionMigrationIT.java}`
- `backend/src/test/java/com/smartbusiness/platform/e2e/E2eFixtureInitializer*Test.java`
- `backend/src/test/java/com/smartbusiness/platform/contract/{ContractDepartmentOptionMigrationIT.java,ContractServiceIT.java}`
- `frontend/src/features/admin/UserRoleManagementPage.spec.ts`
- `frontend/src/features/contract/ContractSheetPage.spec.ts`
- `frontend/src/app/{AppLayout.spec.ts,permission.spec.ts,router.spec.ts}`
- `frontend/src/{App.spec.ts,features/admin/AdminUnavailablePages.spec.ts}`

设计与交付：

- `docs/superpowers/specs/2026-12-19-goal-13-user-management-design.md`
- `docs/superpowers/plans/2026-12-19-goal-13-user-management.md`
- `docs/acceptance/goal-13-user-management.md`

## 测试结果

- 前端：33 个测试文件、169/169 单测通过；新增覆盖退出登录、六位密码和合同部门候选交互。
- 前端 Lint：通过，0 warning。
- 前端 TypeScript：`vue-tsc --noEmit` 通过。
- 前端生产构建：通过，147 个模块；保留既有的大 chunk 提示。
- OpenAPI：生成器退出码 0，重复生成前后四个文件哈希一致。
- 后端：`mvn verify` 完整通过，共 177 项测试，0 failure、0 error、1 个既有条件跳过，`BUILD SUCCESS`（2026-12-23，耗时 14:22）。测试结束时 Surefire 因 Spring Session 定时清理线程等待已关闭的 Testcontainers 数据库而强制结束测试 JVM；未计为测试失败，Maven 最终退出码为 0。
- 浏览器：真实管理员和三类真实普通账号完成创建、登录、权限回显、即时收权、重置密码、旧会话失效、逻辑删除和刷新回读。

## 剩余风险与停止点

1. Flyway 对 MySQL 8.4 提示当前版本官方验证到 MySQL 8.1；本 Goal 的 V1→V17、V16→V17 实迁均成功。
2. Vite 主包仍有超过 500 kB 的既有体积提示，不影响本 Goal 正确性验收。
3. 登录前 `/api/v1/auth/me` 返回 401 是前端识别未登录状态的预期认证探测。
4. “核销金额超过本行支付金额”的业务规则仍单列待确认；本 Goal 未改变财务规则。
5. 独立 `sbp-goal13` 验收栈保留在 5013 供复审；前端、后端和 MySQL 三个容器均为 healthy，后端与 MySQL 未暴露宿主端口；未提交、未 push、未创建 PR。
6. Goal 13 到此停止，等待独立复审。

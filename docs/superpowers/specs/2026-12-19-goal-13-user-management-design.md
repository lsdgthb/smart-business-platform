# Goal 13 用户账号管理与报表权限配置设计

## 目标

将 `/admin/users` 从占位页改为管理员可用的账号管理页。管理员可以分页查询、新增、编辑、重置密码和逻辑删除普通用户，并按预算、合同、异常事项、经营概览四张报表配置查看/编辑权限。普通用户只能看到获授权的业务页面，不能访问管理页面或管理 API。

## 已确认边界

- 只有 `PLATFORM_ADMIN` 管理员和 `PLATFORM_USER` 普通用户两种产品角色。
- 不提供部门、组织、业务组、负责人、数据范围、自定义角色、角色模板或审批功能。
- 新建普通用户由服务端写入 `ALL` 数据范围；历史账号的数据范围保持不变。
- 删除是将 `iam_user.status` 改为 `DISABLED`，不删除业务数据、审计或关联记录。
- 密码仅以 BCrypt 哈希保存；响应、日志、审计、幂等结果均不包含密码或哈希。
- 管理写入继续要求 `IAM_ADMIN`、`ALL` 数据范围和有效 EditGrant。

## 权限模型

新增独立权限 `OVERVIEW_VIEW`。报表权限集合固定为：

- `BUDGET_VIEW`、`BUDGET_EDIT`
- `CONTRACT_VIEW`、`CONTRACT_EDIT`
- `INCIDENT_VIEW`、`INCIDENT_EDIT`
- `OVERVIEW_VIEW`

新增固定角色 `PLATFORM_USER`，只表达普通用户身份，不在共享角色上保存每个用户不同的报表权限。

新增用户级报表权限配置：

- `user_report_permission_profile`：标识该账号已采用用户级报表权限。
- `user_report_permission`：保存该账号被授予的固定报表权限。
- 读取 principal 时，非报表类权限继续来自角色；存在用户级配置时，报表权限仅来自用户级配置；不存在时继续使用历史角色权限。

这个兼容层保证迁移不会改变历史账号；管理员显式编辑权限后只改变目标用户，不影响共享角色或其他用户。编辑姓名不会创建配置或扩大历史有限范围账号权限。

迁移为现有合法账号补充 `OVERVIEW_VIEW`：平台管理员角色直接获得该权限；原先至少具有一项业务查看权限的非管理员账号获得等效用户级概览授权，但保留原 DataScope。经营概览入口需要 `OVERVIEW_VIEW`，其中各指标和下钻仍额外要求对应来源报表的查看权限。

## 数据与并发

`iam_user` 新增 `version BIGINT NOT NULL DEFAULT 0`。公开 API 将版本作为十进制字符串返回和接收。修改姓名/权限、重置密码和删除均使用 `WHERE id = ? AND version = ?`，成功后版本加一；过期版本返回 `OPTIMISTIC_LOCK_CONFLICT`。

用户名按现有二进制排序规则唯一。列表只返回活动用户，管理员也展示但标记不可管理。删除普通用户后立即删除其 JDBC Session；重置密码后删除其全部 JDBC Session。权限收回依靠每次请求执行的 `IamPrincipalRefreshFilter` 立即生效，写入仍先验证 Permission，再验证 EditGrant。

## API 合同

- `GET /api/v1/admin/users?keyword=&page=1&pageSize=20`
- `POST /api/v1/admin/users`
- `PATCH /api/v1/admin/users/{userId}`
- `POST /api/v1/admin/users/{userId}/reset-password`
- `DELETE /api/v1/admin/users/{userId}?version=...`

列表和详情不返回密码字段。写接口均要求 `Idempotency-Key`；密码请求只以不可逆请求摘要参与幂等判断，幂等结果不保存任何密码材料。

权限输入只接受上述七个固定码；服务端强制“编辑蕴含查看”，拒绝没有任何查看权限、未知权限、管理员角色授予以及经营概览编辑权限。

## 前端

用户管理页包含搜索、分页、灰色边框表格，以及新增/编辑、重置密码、删除确认三个弹窗。登录账号创建后只读；角色固定显示“普通用户”。权限矩阵按产品文案展示，全选遵守编辑与查看联动。

导航和路由使用服务端返回的权限：

- 经营概览仅由 `OVERVIEW_VIEW` 控制入口。
- 普通用户没有 `IAM_ADMIN`，因此整个管理菜单为空且不渲染。
- 没有任何编辑或管理权限时不显示“启用编辑”。

## 测试与验收

- 后端集成测试覆盖分页、搜索、创建登录、权限组合、管理员保护、重复用户名、乐观锁、即时收权、重置密码和停用后的旧会话失效、历史有限范围兼容、审计和无明文泄漏。
- 迁移测试覆盖 V16→V17 兼容与重复执行安全性。
- 前端单测覆盖表格、矩阵联动、三类弹窗、分页搜索、权限导航和服务端错误。
- 独立数据库和真实账号完成 22 项浏览器验收及 1440×900 截图；不使用 5002/5008。

## 不变项

Session、CSRF、Permission、DataScope、EditGrant、幂等、乐观锁、审计、年度关账和 BCrypt 均保留。业务金额和支付分摊可见性不变。

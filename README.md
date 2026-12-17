# 数智经营数据平台

数智经营数据平台采用 Vue 3 + TypeScript + Vite 前端、Spring Boot 3 / Java 21 后端和 MySQL 8.4。浏览器经 Nginx 同源访问后端；后端是业务数据、数据范围和权限校验的唯一入口。前端菜单和路由仅改善使用体验，不能替代服务端授权。

## 前置条件

- Docker Desktop（含 Docker Compose）
- Java 21（本地运行后端验证时需要）
- Node.js 24 和 Corepack（本地运行前端命令时需要）
- 用于 CI/E2E 的受控、一次性测试账户和服务账号材料（仅通过 CI secrets 注入）

## 本地启动

1. 复制环境变量模板：macOS/Linux 使用 `cp .env.example .env`；PowerShell 使用 `Copy-Item .env.example .env`。
2. **首次执行 `docker compose up` 前**，在 `.env` 中将 MySQL 的所有 `<...>` 占位值，以及 `IAM_BOOTSTRAP_USERNAME`、`IAM_BOOTSTRAP_PASSWORD`、`IAM_BOOTSTRAP_DISPLAY_NAME` 三项 bootstrap 占位值，替换为仅供本机使用的安全值；不要提交 `.env`。
3. 构建并启动本地开发栈：`docker compose up --build`。
4. 打开 `http://localhost:8088` 并使用首次 bootstrap 的管理员登录；调用 `/api/v1/auth/me` 验证该会话返回的权限。后端健康检查为 `http://localhost:8080/actuator/health`。
5. 首次登录和 `/me` 权限验证完成后，清空 `.env` 中三项 bootstrap 值（保留变量名），再执行：

   ```bash
   docker compose up -d --no-deps --force-recreate backend frontend
   ```

   这会使后续 backend 容器不再接收 bootstrap 凭据；MySQL 配置和卷会保留。fresh 开发栈的业务数据为空是预期行为。

Compose 默认选择受限制的 `dev` profile，以便仅在本地 HTTP 栈使用不安全 Cookie。它不是生产部署配置；生产环境必须使用 HTTPS、受管秘密存储和显式的生产 profile，且不得开启 `IAM_SESSION_DEVELOPMENT_ALLOW_INSECURE_COOKIE`。

MySQL、后端和前端/Nginx 都配置了健康检查。停止服务并删除容器使用 `docker compose down`；如需同时删除本地数据库卷，使用 `docker compose down --volumes`。

## 首次管理员初始化

系统没有默认生产管理员密码，也不会生成隐式 Spring 用户。只有在下列三个变量**同时**由部署人员提供时，空数据库才会创建第一个管理员：

```text
IAM_BOOTSTRAP_USERNAME
IAM_BOOTSTRAP_PASSWORD
IAM_BOOTSTRAP_DISPLAY_NAME
```

将这些值存入本机未提交的 `.env` 或生产受管秘密存储，不要写入源码、日志、README、Compose 默认值或 CI 输出。三者缺任一项时应用会拒绝不完整初始化；已存在用户时再次初始化也会被拒绝并留下安全审计记录。

当前版本尚未提供用户/角色管理和审计查询 HTTP API。因此相应前端页面会明确显示“当前版本不可用”，不会读取内部表、伪造记录或绕过服务端授权。

## 导航与草稿

登录后主导航按服务端返回的当前会话权限显示经营概览、预算、合同与异常事项；“管理”下按权限显示年度、字典、用户角色、审计和导入任务。服务端仍对每个 API 请求独立执行权限、数据范围、编辑授权、CSRF 和并发校验。

预算和合同整表的草稿只保存在内存中。切换业务年度、切换页面或刷新前，如果存在未保存草稿，浏览器会要求先保存或确认放弃。平台不会将令牌、CSRF、密码、草稿或业务数据写入 localStorage、sessionStorage 或 IndexedDB。

全局客户端错误只展示可安全提供给支持人员的请求编号；不会在页面或非生产控制台输出异常细节、凭据或业务数据。

## 受控导入与导出

1. 在“管理 → 导入任务”选择预算或合同模块和业务年度，下载当前版本模板。
2. 上传 XLSX 到暂存区并运行预检；系统会拒绝公式、错误金额单位、超精度金额和不安全压缩包。
3. 先查看影响预览，再执行一次性确认写入。不要将预检成功等同于写入成功。
4. 使用页面的导出链接获取当前会话数据范围内的数据；不要依赖客户端筛选作为数据范围控制。

导入、导出、字典停用和整表保存都必须经过后端权限、数据范围与版本校验。金额和版本以精确字符串/整数语义传输，不应在自动化脚本中转换为 JavaScript `number`。

## 迁移、备份与恢复

应用启动时由 Flyway 对数据库执行版本化迁移；Flyway `clean` 已禁用。部署前请在隔离的空库和目标版本副本上先运行：

```bash
./backend/mvnw verify
docker compose config
```

生产备份、恢复和保留策略应使用组织批准的 MySQL 受管备份。仅在维护窗口内对隔离副本演练恢复，并验证应用健康检查、Flyway 版本与业务数据范围。不得用 `docker compose down --volumes` 作为生产清理或恢复操作；该命令会删除本地开发卷。

若需在本地创建逻辑备份或恢复测试，请由已获授权的操作者在未记录凭据的终端中运行 MySQL 工具，将备份文件保存在受保护位置，并在恢复前停止写入流量。备份包含业务与身份数据，应按照生产敏感数据处理。

## 测试与静态检查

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

Windows 可使用 `backend\mvnw.cmd verify` 运行后端验证。`test:e2e` 在 CI 中会先验证 fixture 输入和 `SPRING_PROFILES_ACTIVE=e2e`；缺少任意必需输入或使用其他 profile 均会失败，绝不会以全跳过的方式报告通过。

Compose E2E 只能使用独立的 `compose.e2e.yaml`，绝不能以 `compose.yaml --profile e2e` 运行。请将受管 E2E secrets 写入未提交的 `.env.e2e`，然后在 macOS、Linux、PowerShell 或 cmd 中使用同一命令：

```bash
docker compose --env-file .env.e2e -f compose.e2e.yaml --profile e2e up --build --abort-on-container-exit --exit-code-from e2e
docker compose --env-file .env.e2e -f compose.e2e.yaml --profile e2e down --volumes --remove-orphans
```

`compose.e2e.yaml` 固定使用项目 `smart-business-platform-e2e`、私有 `mysql-e2e-data` 卷和 `SPRING_PROFILES_ACTIVE=e2e`；它不暴露应用宿主端口，也不读取或修改开发用 `mysql-data`。第二条命令仅销毁该独立 E2E 项目的容器和卷，应在每次本地 E2E 运行后执行；CI 无论测试结果如何都会执行同等清理。调用方不应手动导出 profile，以免掩盖该受控契约。

`e2e` Spring profile 在启动时只为该一次性环境创建确定性测试身份、最小权限、范围对照业务数据和受限 MCP 服务账号；它没有 HTTP 初始化端点，也不会在 `dev` 或生产 profile 加载。所有材料必须由受管 secrets 注入，且不得放入 `.env.example`、源码、日志或报告：

```text
E2E_LEADER_USERNAME
E2E_LEADER_PASSWORD
E2E_BUDGET_USERNAME
E2E_BUDGET_PASSWORD
E2E_CONTRACT_USERNAME
E2E_CONTRACT_PASSWORD
E2E_CONCURRENCY_USERNAME
E2E_CONCURRENCY_PASSWORD
E2E_RESTRICTED_USERNAME
E2E_RESTRICTED_PASSWORD
E2E_MCP_TOKEN
```

后端只保存测试用户的密码哈希和 MCP bearer 的 SHA-256 哈希；原始 bearer 仅作为 E2E 运行时 secret 使用，不能复用为生产凭据。写入类 Playwright 场景在每个独立浏览器 session 中通过真实 CSRF 和 edit-grant 端点重新认证，权限拒绝场景也带有效 CSRF 令牌以覆盖授权层而非 CSRF 短路。

前端依赖必须由受信任的 pnpm 生成 `frontend/pnpm-lock.yaml` 后，以 `--frozen-lockfile` 进行本地、Docker、Compose 和 CI 安装；不得手写 lockfile 或使用非冻结安装绕过可复现性。MCP E2E 只接受受限服务账号的环境令牌，绝不将其写入测试源码或日志。

CI 顺序为：格式/编译与 JUnit/Testcontainers/Flyway 空库验证、前端 lint/typecheck/Vitest/OpenAPI 漂移、E2E 输入预检、Compose Playwright、依赖漏洞/许可证/Secret/前后端运行时镜像扫描和 SPDX SBOM。扫描均配置为发现问题即失败。

## 应玄work 联调

应玄work 联调应通过已部署的本平台 API、MCP 端点和受控的测试账户进行，双方各自维护源码与秘密。不得修改、复制或读取 `D:\yingxuan-work` 的源码、凭据或认证模式，也不要将该目录挂载到 Compose、CI 或 E2E 容器中。

联调前应由双方确认 API 契约、数据范围、测试数据保留期和撤销方案。MCP 联调只使用有效期受限、最小范围的服务账号，并通过组织的秘密管理渠道交换；Bearer 令牌不得放进聊天记录、命令历史、README、环境模板或测试报告。

## 安全约束

- 不存在默认生产管理员密码；生产凭据只由受管秘密存储注入。
- `.env.example` 只含变量名与占位值；真实密钥、密码和本地 `.env` 均不得提交。
- 前端菜单和路由守卫不是授权边界；全部 API 授权继续由服务端执行。
- 不将令牌、CSRF、密码、草稿或业务数据写入浏览器持久化存储。
- 生产环境应通过 HTTPS 与受管秘密存储运行，不能复用 Compose 的本地开发 profile 或占位值。

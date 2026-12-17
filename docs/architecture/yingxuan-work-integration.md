# 应玄work 远程 MCP 联调

本期只在 smart-business-platform 中提供远程 MCP Adapter；**不修改 `D:\yingxuan-work`，也不复制其源码、密钥、配置或认证模式**。

## 连接配置

将应玄work 的 MCP client 配置为远程 HTTP endpoint：

- URL：`https://<smart-business-platform-host>/mcp/v1/business-platform`
- Method：`POST`
- Header：`Authorization: Bearer ${SMART_BUSINESS_MCP_BEARER_TOKEN}`
- Content-Type：`application/json`

`SMART_BUSINESS_MCP_BEARER_TOKEN` 必须通过应玄work 自身的受管秘密/环境变量注入。不要把 token 写入仓库、日志、URL、query parameter 或自定义 `X-Api-Key` header。该平台仅接受单一 `Authorization: Bearer` header；cookie、query key 和替代 key header 一律不能认证。

平台管理员在本平台中创建受限 API client、为其显式映射数据范围，并为 key 授予所需 scopes。原始 key 只应在签发时交给秘密管理系统；平台数据库与审计记录只保留 hash、前缀、状态和生命周期数据。

## MCP 请求和响应

初始化请求示例：

```json
{"jsonrpc":"2.0","id":"init-1","method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{}}}
```

成功响应会包含 `result.protocolVersion`、`result.capabilities.tools` 和 serverInfo。随后 client 发送 `tools/list`；返回工具严格按该 Bearer client 的 tool scope、源域 read scope 和服务器映射的 DataScope 裁剪，绝不依据应玄work 传来的身份、部门或范围。

当前可能发现的工具：

- `business_metrics_catalog`：可见已登记指标的口径和受限维度。
- `business_metrics_query`：通过受限指标 DSL 查询一个可见指标。
- `business_records_query`：查询固定 `INCIDENT` 记录摘要。
- `business_record_get`：按 UUID 读取一个范围内的 `INCIDENT` 记录。

调用使用 JSON-RPC `tools/call`，例如：

```json
{"jsonrpc":"2.0","id":"metric-1","method":"tools/call","params":{"name":"business_metrics_query","arguments":{"metricId":"INCIDENT_ESTIMATED_IMPACT","year":2026,"limit":10}}}
```

工具成功和业务拒绝都返回 HTTP 200 的 Tool Result。应玄work 必须读取 `result.isError`，并将 `result.content[0].text` 解析为 JSON；成功结果中的金额（例如 `amountCents`、`estimatedImpactCents`）和 version 都是字符串。工具错误 text 只会是安全的稳定 code，例如 `TOOL_FORBIDDEN`、`TOOL_ARGUMENTS_INVALID` 或 `RATE_LIMITED`，不包含 key、scope 细节、SQL 或越权记录信息。未经认证、撤销、过期或禁用的 key 返回既有 RFC 9457 `401 AUTH_REQUIRED`。

## 安全与运维边界

- 不传递 SQL、表名、字段表达式、函数、任意排序/操作符、client identity 或 `dataScope`。未知字段会被拒绝。
- 数据范围始终由 `api_client_data_scope` 映射得到；没有显式映射默认 deny。
- 每个服务 client 都有独立滑动窗口限流，并在 key 到期、撤销、client 禁用或源权限移除后拒绝。
- 每次已认证的工具调用审计 tool 名称、参数/响应 hash、耗时、返回数量和结果状态，不审计 bearer 或原始查询内容。
- 调试时可使用返回的 `X-Request-Id` 与平台审计事件关联；不要在 support ticket 中粘贴 bearer token。

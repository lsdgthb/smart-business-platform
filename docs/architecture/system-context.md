# 系统上下文

数智经营数据平台是公司预算、合同履约、实际支付分摊和经营异常事项的权威业务入口。

```text
经营人员、审核人员、领导
          |
          v
Vue SPA -- 同源 HTTP / Session + CSRF --> Nginx --> Spring Boot 模块化单体 --> MySQL 8
                                                     ^
                                                     |
                                      受限 REST / MCP Adapter（后续任务）
                                                     |
                                                应玄work
```

浏览器只访问前端和后端 HTTP 接口。Spring Boot 服务是数据库、权限、审计、导入导出和集成请求的唯一入口；前端、应玄work 与 MCP Adapter 都不得直连 MySQL 或执行任意 SQL。

本地开发使用 Docker Compose 启动 MySQL、后端及 Nginx 托管的前端。生产部署必须通过安全的环境变量或受管秘密存储注入凭据，且不得配置默认管理员密码。

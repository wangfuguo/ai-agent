# 运单查询 MCP Server 设计

日期：2026-12-31 · 状态：已与用户确认（方案一）

## 目标

独立的 Spring Boot MCP Server 项目，通过 MCP 协议（SSE 传输）对外提供阿里云 RDS MySQL `tms.t_opr_waybill`（运单表，约 748 万行）的只读查询能力，供任意 MCP 客户端（Qoder/Claude Desktop/Cursor 等）使用。

## 技术选型

- Spring Boot 4.2.0 + Java 17（与 ai-agent 主项目对齐），独立 Maven 工程，目录 `waybill-mcp-server/`，端口 8090
- MCP 官方 Java SDK `io.modelcontextprotocol.sdk:mcp:0.10.0`，`HttpServletSseServerTransportProvider`（SSE 端点 `/sse`，消息端点 `/mcp/message`），不依赖 Spring AI
- JSqlParser 4.9 做只读 SQL 校验；Spring JDBC + HikariCP（read-only）+ mysql-connector-j 9.7.0
- 凭据走环境变量 `WAYBILL_DB_USER` / `WAYBILL_DB_PASSWORD`，不落盘

## 工具接口（4 个）

| 工具 | 入参 | 行为 |
|---|---|---|
| `get_waybill` | `code`（运单编号，必填） | 唯一索引精确查单，返回单条全部非敏感字段 |
| `query_waybills` | `dispatchCode`/`status`/`driverStatus`/`destinationOrgCode`/`departureTimeFrom`/`departureTimeTo`/`signTimeFrom`/`signTimeTo`（均可选），`limit`（默认 20，上限 200）、`offset` | 白名单字段参数化查询，按 `actual_departure_time` 倒序 |
| `describe_waybill_schema` | 无 | 实时读 information_schema 列名/类型/中文注释 + DISTINCT 状态枚举（走索引，实测 <40ms） |
| `execute_readonly_sql` | `sql` | 兜底灵活查询，经 SqlGuard 校验后执行 |

## 安全底线

1. 敏感字段 `payee`、`opening_bank`、`due_bank_card_no` 完全排除：不进 schema、结构化查询不 SELECT、SQL 文本中出现即拒绝、结果集按列名二次过滤（防 `SELECT *`）
2. SqlGuard：仅单条 PlainSelect；拒绝注释/多语句/INTO/FOR UPDATE；表名仅限 `t_opr_waybill`；强制 LIMIT ≤ 200（缺省补 200）
3. 执行层：`setMaxRows(200)` + `setQueryTimeout(10s)` 双保险；Hikari read-only + 数据库只读账号 `tms_read`
4. 工具异常以 `isError=true` 的文本返回给 LLM，不抛协议错误

## 已验证事实（2026-12-31 实测）

- 库可连，表 7,479,473 行；`code`/`dispatch_code` 唯一索引，`status`/`driver_status`/`actual_departure_time`/`sign_time` 等有普通索引
- `status` 枚举：WAIT_DEPART / IN_TRANSIT / IN / SIGNED / BEEN_ABANDONED / DELETE
- `driver_status` 枚举：ASSIGNED / STARTED / BY_STATION / UNLOAD / RECEIVED / SIGNED / IN / BEEN_ABANDONED
- 样例单号：Y261230000297、Y261231000004

## 测试与验收

- 单测：SqlGuard 全规则覆盖；WaybillQueryService 用 H2（MySQL 模式）建同构表验证查询/敏感列过滤/LIMIT
- 端到端：启动服务连真实库，走 MCP 协议 initialize → tools/list → tools/call 逐一验证 4 个工具
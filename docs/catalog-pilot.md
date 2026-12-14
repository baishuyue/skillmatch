# 本机只读岗位目录：数据库与后端验证

**本机合成数据试点，不是可对外开放的招聘 API。** 这里有两条不同的路径：

- **原有桌面版**：JavaFX `ui/AppContext` → DAO / `database/ConnectionManager`（HikariCP）→ MySQL。数据实际落库；退出应用不清空数据。`demo` 可为本机空库建表并写入演示数据；`managed` 只校验所需表和 `match_results.rank_no`，不建表、不写入演示数据，也不代表已迁移至托管云。
- **新目录试点**：不启动 JavaFX，单独启动 `server/CatalogServer` → 只读连接池 → `jobs`。客户端 `catalog/CatalogClient` 只知道本机 HTTP 端口，不需要数据库口令；它是可验证的读取边界，**尚未替换现有桌面功能**。两者共享一个构建产物，不要求同时运行。目录进程没有建库、种子、迁移或管理员接口。

## 准备与启动

1. JDK 21，带 `jdk.httpserver` 模块。按[发布检查单](release-readiness.md)完成本机隔离演示环境初始化及构建，产物为 `target/skillmatch-1.0.0-shaded.jar`。不要把 `db/schema.sql` 当成现有数据库的升级脚本。
2. 仅在本机 **合成数据** MySQL 上为目录单独配置一个随机口令账号（例如 `skillmatch_catalog`），只授予下列列级读取权限。不能复用 root、桌面账号或生产中的用户。示例假设 MySQL 从 localhost 接收本机连接且库名为 `skillmatch`；若不同，由数据库管理员按实际隔离库名和受限本机来源调整。不要授予全库访问权。

   ```sql
   GRANT SELECT (id, title, company_name, city, employment_type, work_mode, status)
     ON skillmatch.jobs TO 'skillmatch_catalog'@'localhost';
   ```

3. 在**独立进程环境**里设置下表参数，勿把口令写入代码、命令行参数或版本库。使用 MySQL 自带的连接加密能力（Connector/J `sslMode=REQUIRED`）；不支持 TLS 的实例不会就绪。这里不提供远程服务器身份校验方案。

| 变量 | 值 |
| --- | --- |
| `SKILLMATCH_CATALOG_DB_NAME` | 必填：`skillmatch`、`skillmatch_ui`，或以 `skillmatch_demo` / `skillmatch_test` / `skillmatch_pilot` 开头的隔离库 |
| `SKILLMATCH_CATALOG_DB_USER` | 必填：`skillmatch_catalog`，可加下划线及 1–12 个小写字母、数字、下划线作为后缀 |
| `SKILLMATCH_CATALOG_DB_PASSWORD` | 必填：上述专用账号口令，仅由服务进程获取 |
| `SKILLMATCH_CATALOG_DB_PORT` | 默认 3307 |
| `SKILLMATCH_CATALOG_PORT` | 默认 18081；与数据库端口不同，两个端口均限 1024–65535 |

目录服务只接受这五个 `SKILLMATCH_CATALOG_*` 参数，不自动读取桌面的 `.env`、数据库 URL 或账号。HTTP、MySQL 均固定为 `127.0.0.1`。本机其他进程也可读取目录，因此**不要**使用真实数据、端口转发或反向代理。

```sh
java -cp target/skillmatch-1.0.0-shaded.jar com.dgut.skillmatch.server.CatalogServer
```

在另一个终端核对结果（默认端口）：

```sh
curl --noproxy '*' http://127.0.0.1:18081/healthz
curl --noproxy '*' http://127.0.0.1:18081/readyz
curl --noproxy '*' "http://127.0.0.1:18081/v1/jobs?after=0&limit=3"
```

先确认 `/readyz` 为 200，再查看目录。只有 `/healthz` 正常时，应检查专用账号的授权、TLS、库名与 `jobs` 结构；不要改用高权限账号兜底。Ctrl+C 停止服务，未改动桌面启动方式、数据库结构和数据。

## 接口与测试

- `GET /healthz` 返回 `{"status":"UP"}`，只表示进程可响应。`GET /readyz` 使用与目录相同的 SQL 执行一次小查询，成功返回 `{"status":"READY"}`，不要求有岗位。它不是全库完整性检查。
- `GET /v1/jobs?after=0&limit=20` 只读 `PUBLISHED` 岗位，按主键升序。返回 `items`（字段：`id,title,companyName,city,employmentType,workMode`）和 `nextAfter`；下一次用它作为 `after`，为 `null` 时结束。`after` 为非负 Java long，`limit` 为 1–50；省略时分别为 0 和 20。每页按当前已发布状态读取，不是跨页事务快照。
- 非法参数 400、非本机 Host 或带 Origin 的请求 403、未定义路径 404、非 GET 方法 405、数据库不可用 503；应用响应带 `X-Request-Id`、`Cache-Control: no-store`。错误只返回稳定错误码，不回传 SQL 或连接信息。连接池上限 4，取连接等待上限 1.8 秒，单条 SQL 超时 2 秒。禁止把这些上限当作吞吐或延迟实测。
- 运行 `sh ./mvnw -Dtest=CatalogServerTest,CatalogMySqlIntegrationTest test`（Windows 用 `mvnw.cmd`）；沿用项目的守护测试库配置，不会自动创建目录服务账号。单测覆盖配置拒绝、方法、分页校验以及数据库不可用；集成测试通过真实回环 HTTP 和 MySQL 验证输出字段、无重复分页及归档后不可见。独立进程的列级账号和 TLS 需另按上述步骤验收。

## 突发流量与退避

- 读库准入已满或等待超时：HTTP 503，错误码 `CATALOG_BUSY`，带 `Retry-After: 1`。稍后再试，**不要**立即循环。数据库故障仍返回 503 `CATALOG_UNAVAILABLE`，不带该提示。
- [本机负载实测与复现](catalog-capacity.md)区分内容正确的成功响应、过载拒绝和其他错误；覆盖合成数据、独立进程与恢复，不适用于桌面直连、采集或生产 SLA。

## 上线前仍缺什么

现有 `PUBLISHED` 仅表示项目中的发布状态，不等于企业、来源、时效和审核均已核验。服务没有身份、会话、私有资料、写操作或生产级访问控制。下一阶段按[市场版技术决策](market-release-architecture.md)拆分服务/桌面产物，先落实 HTTPS、邀请和撤权、账号与对象授权、岗位审核和到期机制，再迁移私人数据和写操作，移除桌面 JDBC/DAO/演示种子及数据库凭据。生产迁移、备份恢复、真实 Windows 安装与负载验收需单独完成。

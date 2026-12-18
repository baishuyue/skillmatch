# 本机只读岗位目录：数据库与后端验证

**本机合成数据试点，不是可对外开放的招聘 API。** 这里有两条不同的路径：

- **原有桌面版**：JavaFX `ui/AppContext` → DAO / `database/ConnectionManager`（HikariCP）→ MySQL。数据实际落库；退出应用不清空数据。`demo` 可为本机空库建表并写入演示数据；`managed` 只校验所需表和 `match_results.rank_no`，不建表、不写入演示数据，也不代表已迁移至托管云。
- **新目录试点**：不启动 JavaFX，单独启动 `server/CatalogServer` → 只读连接池 → `catalog_public_jobs_v1` 授权视图。客户端 `catalog/CatalogClient` 只知道本机 HTTP 端口，不需要数据库口令；它是可验证的读取边界，**尚未替换现有桌面功能**。两者共享一个构建产物，不要求同时运行。目录进程没有建库、种子、迁移或管理员接口。

## 谁能出现在目录

`PUBLISHED` 只说明桌面系统发布过。新装目录默认为空，**不会把已有岗位、种子数据或线索自动转成公开岗位**。服务账户无权访问原表。每条查询在同一条 MySQL 语句里检查下列条件，再按 ID 取至多 `limit+1` 条。

- **来源**：岗位上的 `source` 必须逐字节匹配已登记来源和本次复核的来源。标识限小写英文字母开头、最多 50 个小写字母/数字/点/横线/下划线；空值、未登记来源、`SEED`、`unknown` 等占位值无效。登记不等于许可。
- **授权**：`catalog_source_rights_v1` 每来源一条当前记录。明确允许公开、状态 ACTIVE、凭据引用非空、授权版本与岗位复核一致、授权已生效且未到期，未记撤销。换约必须更换不可重用的 16 字节授权版本（如新 UUID 的二进制值）。不把旧授权改回 ACTIVE 来恢复访问。
- **岗位**：`catalog_job_releases_v1` 每岗位一条当前记录。只接受 APPROVED、复核凭据非空、核验与批准时间有序、尚在保鲜期且未撤销的记录。即使状态尚未同步，任一撤销时间非空即隐藏。单一主键避免重复输出和撤销后回退到其他历史记录。
- **内容**：仅内部的 `catalog_versions_v1` 从 `jobs` 当前整行生成带字段顺序、空值和版本标记的 SHA-256。复核时固定当时的摘要，**不可自动随修改刷新**。更改标题、城市、内容、来源等后即使 `updated_at` 未变也不能沿用旧审批。摘要表示内容而非永不重复的事件序号，不涵盖其他表；增加输出字段或调整编码、MySQL 版本时先验证摘要兼容性，再按需重新复核。
- **时间**：现有 `jobs.published_at` 是北京时间（见 `JdbcTimes`），减 8 小时后比较。新表所有 `*_utc` 都是 UTC 的 `DATETIME(6)`，不取工作站时间。发布时间和许可生效时间均不得晚于核验；核验 ≤ 批准 ≤ 本次语句的 `UTC_TIMESTAMP(6)`，且当前时间严格早于许可到期和岗位保鲜截止，任一到点即消失。跨页请求不共享快照。

这两张表只承载已核实的当前结果，不负责判断证据是否合法，也不是不可篡改的审批历史。目前**没有真实授权、审核写入入口或自动放行流程**。后续接入审核服务时，需由独立角色保留原始凭据与审计历史，原子更新状态、撤销和版本。不要向目录服务授予这些权限。

## 安装：仅供隔离的合成数据环境

1. JDK 21（含 `jdk.httpserver`）、MySQL 8.4。按[发布检查单](release-readiness.md)构建 `target/skillmatch-1.0.0-shaded.jar`。以下以独立的 `skillmatch_pilot` 为例，假设其中已有和本项目相同结构的 `jobs` 表，不能与日常桌面库、生产库共用。不要把 `db/schema.sql` 当升级脚本。
2. 管理员复核目标库、备份及对象名。在指定库一次执行 [db/catalog-release.sql](../db/catalog-release.sql)，只新建两张空表和一个内部 `SQL SECURITY INVOKER` 视图。不会清空既有对象；DDL 分条提交，遇错即停，核对已建对象后再处理，禁止 `--force`。
3. 管理员独立创建仅限本机且 `REQUIRE SSL` 的专用视图所有者与运行账号，口令互不相同。以下账号的 host 必须匹配服务器看到的本机来源；不要给 `%` 通配来源。只在专用环境中授予所有者新建视图和读取下列对象的权限（整行参与摘要）：

   ```sql
   GRANT CREATE VIEW ON `skillmatch\_pilot`.* TO 'sm_catalog_owner'@'localhost';
   GRANT SELECT ON skillmatch_pilot.jobs TO 'sm_catalog_owner'@'localhost';
   GRANT SELECT ON skillmatch_pilot.catalog_versions_v1 TO 'sm_catalog_owner'@'localhost';
   GRANT SELECT ON skillmatch_pilot.catalog_source_rights_v1 TO 'sm_catalog_owner'@'localhost';
   GRANT SELECT ON skillmatch_pilot.catalog_job_releases_v1 TO 'sm_catalog_owner'@'localhost';
   ```

4. 用**视图所有者**连接该库执行 [db/catalog-public.sql](../db/catalog-public.sql)，禁止以 root 定义该视图。断开后由管理员收回建视图权限并锁定该账号。运行账号只读取最终六列视图，不能再保留旧版对 `jobs` 的任何授权。核对实际 `SHOW GRANTS` 和视图 DEFINER，使用新建的空权限账号比复用旧账号更安全。

   ```sql
   REVOKE CREATE VIEW ON `skillmatch\_pilot`.* FROM 'sm_catalog_owner'@'localhost';
   ALTER USER 'sm_catalog_owner'@'localhost' ACCOUNT LOCK;
   GRANT SELECT ON skillmatch_pilot.catalog_public_jobs_v1 TO 'skillmatch_catalog'@'localhost';
   SHOW GRANTS FOR 'skillmatch_catalog'@'localhost';
   ```

5. 若安装或核验失败，保持目录服务关闭，撤销运行账号视图权限。不得切回只查 `PUBLISHED` 的旧进程兜底。正常启动后，授权表空应为 200 空列表；缺视图、依赖表或权限必须为 503，`/healthz` 仍应可达。

## 启动

在**独立进程环境**里设置下表参数，勿把口令写入代码、命令行参数或版本库。使用 MySQL 自带的连接加密能力（Connector/J `sslMode=REQUIRED`）；不支持 TLS 的实例不会就绪。这里不提供远程服务器身份校验方案。

| 变量 | 值 |
| --- | --- |
| `SKILLMATCH_CATALOG_DB_NAME` | 必填：`skillmatch`、`skillmatch_ui`，或以 `skillmatch_demo` / `skillmatch_test` / `skillmatch_pilot` 开头的隔离库 |
| `SKILLMATCH_CATALOG_DB_USER` | 必填：`skillmatch_catalog`，可加下划线及 1–12 个小写字母、数字、下划线作为后缀 |
| `SKILLMATCH_CATALOG_DB_PASSWORD` | 必填：上述专用账号口令，仅由服务进程获取 |
| `SKILLMATCH_CATALOG_DB_PORT` | 默认 3307 |
| `SKILLMATCH_CATALOG_PORT` | 默认 18081；与数据库端口不同，两个端口均限 1024–65535 |
| `SKILLMATCH_CATALOG_BROWSE_ENABLED` | 默认 `false`，只接受小写 `true` 或 `false`；开启时限 `skillmatch_pilot`、`skillmatch_test`，可追加以单个下划线分隔的小写字母数字段，仍受原库名长度限制 |

目录服务只接受这六个 `SKILLMATCH_CATALOG_*` 参数，不自动读取桌面的 `.env`、数据库 URL 或账号。HTTP、MySQL 均固定为 `127.0.0.1`。本机其他进程也可读取目录，因此**不要**使用真实数据、端口转发或反向代理。

```sh
java -cp target/skillmatch-1.0.0-shaded.jar com.dgut.skillmatch.server.CatalogServer
```

在另一个终端核对结果（默认端口）：

```sh
curl --noproxy '*' http://127.0.0.1:18081/healthz
curl --noproxy '*' http://127.0.0.1:18081/readyz
curl --noproxy '*' "http://127.0.0.1:18081/v1/jobs?after=0&limit=3"
```

先确认 `/readyz` 为 200，再查看目录。只有 `/healthz` 正常时，应检查专用账号的授权、TLS、库名、两层视图和依赖表；不要改用高权限账号兜底。正常停止（例如 Ctrl+C）时，目录先停止新的数据源读取，再关闭监听；已有连接上的新请求和仍排队的读取不会进入数据源，能够发送响应时返回 503。已开始的读取最多有 5 秒把原本的响应发完，再中断仍未结束的工作并关闭连接池。已在处理的故障仍按原有规则返回 503，不会伪装成成功。超过宽限时间或强制结束进程时，客户端可能只收到连接错误，应稍后重新检查就绪状态。5 秒是 HTTP 排空预算，不是整个进程退出、数据库取消或客户端送达的保证。目录进程本身不会修改数据库。

## 浏览器入口（默认关闭）

在确认**只含合成数据**的隔离实例上，先按上面的步骤建视图和只读账号。库名符合规则不代表内容已核实。再为目录服务进程单独设置 `SKILLMATCH_CATALOG_BROWSE_ENABLED=true`，重新运行上面的 Java 命令。浏览器打开 `http://127.0.0.1:18081/catalog/`（含末尾斜杠，端口以实际配置为准）。不用 JavaFX、数据库口令、登录或外部网页。这里只能查看岗位名称、单位、城市、用工类型和办公方式，不能搜索、申请、访问简历或查看推荐。无需生成新桌面安装包。

- 页面、`app.css`、`app.js` 是三个固定打包资源，加载不查数据库；没有目录遍历、文件下载或客户端读取配置的入口。页面端只请求同源 `GET /catalog/jobs?after=0&limit=20`。两个目录接口和就绪探针共用一个准入控制器、连接池与授权视图，不按入口扩容。
- 浏览器接口返回同样的六个字段和分页结构，但 **`id` 和非空 `nextAfter` 都是十进制字符串**，范围为 1 至 9223372036854775807；第一页请求使用 `after=0`。不使用 JavaScript Number 保存游标。旧 `/v1/jobs` 保留 JSON 数字。浏览器只接受带 `X-SkillMatch-Catalog-Policy: public-jobs-v1` 的有效成功响应，遇到未知字段、顺序或游标异常、缺少标记等不显示结果，不降级调用旧接口。标记是兼容性检查，不是身份验证。
- 使用 Tab 和 Enter 可跳到翻页区。重新读取或离开页面会清除旧列表，只在当前页面内存里记住翻页位置。上一页、刷新、重新显示时重新读取。**改动或撤权在下一次读取时反映，不会向已经打开的标签页推送。** 当前页读空可返回首页；首页读空不表示离线。繁忙至少等一秒后手动重试；服务不可用、连接失败和超时分别提示，不自动轮询。
- **回退**：停进程，取消开关或设为 `false` 后重启；确认 `/catalog/` 和 `/catalog/jobs` 均为 404。不会更改视图权限、桌面库或目录 API；若要同时停用目录读取，应关闭整个服务并按需撤销读取授权。

### 复现打包页验收

1. 在**全新可丢弃本机 MySQL 8.4** 上先准备空的 `skillmatch_test_catalog_web` 库，并以 `CREATE TABLE skillmatch_test_catalog_web.jobs LIKE skillmatch.jobs` 仅复制同实例项目表的定义。源表须来自该隔离环境的 schema；不连接日用库。按安装说明在新库执行 `db/catalog-release.sql`，再由安装人员在批处理模式执行 [合成岗位夹具](../scripts/fixtures/catalog-browse.sql) 一次，遇错即停。21 行均为虚构，授权仅有效一天，ID 超过 JavaScript 的安全整数上限。服务账号只读最终视图，不得执行夹具。
2. 按上文完成视图安装、锁定专用所有者、授予运行账号最终视图查询权限，确认唯一的合成数据集共 21 行。使用当前构建的 shaded JAR 启动，先检查开关关闭时四个路径均返回 404，开启后再测。服务不可用时先检查 `/readyz`，不要提权。
3. 在**另一干净终端**中用 Node 22 和独立安装的测试依赖 `playwright-core@1.51.1`（例如 `npm install --prefix <临时目录> --ignore-scripts --no-audit --no-fund playwright-core@1.51.1`，将该目录下的 `node_modules` 设为 `NODE_PATH`），不要给浏览器进程注入任何 `SKILLMATCH_*` 变量。已有 Edge 时在仓库根运行 `node scripts/catalog-browser-smoke.cjs 18081 msedge`，也可使用 `chrome`。脚本不安装浏览器、不启动数据库或服务。截图仅存于 `target/catalog-browser/`。
4. 脚本先以 1280×900 和 390×844 请求真实页面、键盘翻页、刷新并用浏览器后退，再单独模拟生命周期和异常响应，验证空页、契约、超时及退避。模拟网络异常不代表生产故障或性能测试。实际改动、撤权、缺授权表和受限权限用下面的 MySQL 集成测试核实。完成后停止临时服务和数据库，销毁隔离实例。

## 接口与测试

- `GET /healthz` 返回 `{"status":"UP"}`，只表示进程可响应。`GET /readyz` 使用与目录相同的 SQL 执行一次小查询，成功返回 `{"status":"READY"}`，不要求有岗位。它不是全库完整性检查。
- `GET /v1/jobs?after=0&limit=20` 只读这次查询时满足全部授权条件的岗位，按主键升序。返回 `items`（字段：`id,title,companyName,city,employmentType,workMode`）和 `nextAfter`；下一次用它作为 `after`，为 `null` 时结束。`after` 为非负 Java long，`limit` 为 1–50；省略时分别为 0 和 20。每页重新判断资格，不是跨页事务快照。
- 非法参数 400、非本机 Host 或带 Origin 的请求 403、未定义路径 404、非 GET 方法 405、数据库不可用 503；应用响应带 `X-Request-Id`、`Cache-Control: no-store`。错误只返回稳定错误码，不回传 SQL 或连接信息。连接池上限 4，取连接等待上限 1.8 秒，单条 SQL 超时 2 秒。禁止把这些上限当作吞吐或延迟实测。
- 运行 `sh ./mvnw -Dtest=CatalogServerTest,CatalogBrowseTest,CatalogCapacityTest,CatalogMySqlIntegrationTest test`（Windows 用 `mvnw.cmd`）；仅在独立、可丢弃的本机 MySQL 8.4 测试实例中运行。集成测试沿用项目守护测试库配置，另建随机测试库及两个一次性 TLS 账号，验证受限权限、内容变更、撤权、时区和到期边界、满页与空页、依赖缺失；正常结束清理随机库和临时账号。独立进程另按[合成负载](catalog-capacity.md)验收。

## 突发流量与退避

- 读库准入已满或等待超时：HTTP 503，错误码 `CATALOG_BUSY`，带 `Retry-After: 1`。稍后再试，**不要**立即循环。数据库故障仍返回 503 `CATALOG_UNAVAILABLE`，不带该提示。
- [本机负载实测与复现](catalog-capacity.md)区分内容正确的成功响应、过载拒绝和其他错误；覆盖合成数据、独立进程与恢复，不适用于桌面直连、采集或生产 SLA。

## 上线前仍缺什么

现有 `PUBLISHED` 仅表示项目中的发布状态，不等于企业、来源、时效和审核均已核验。服务没有身份、会话、私有资料、写操作或生产级访问控制。下一阶段按[市场版技术决策](market-release-architecture.md)拆分服务/桌面产物，先落实 HTTPS、邀请和撤权、账号与对象授权、岗位审核和到期机制，再迁移私人数据和写操作，移除桌面 JDBC/DAO/演示种子及数据库凭据。生产迁移、备份恢复、真实 Windows 安装与负载验收需单独完成。


## 浏览器里的岗位能保留多久？

授权视图按每次查询的时间核对许可、撤销与保鲜期。浏览器只收到六个岗位字段，无法判断某条为何消失，也不应披露审批记录。页面现在从本次读取请求开始计时：一分钟到期主动收起非空列表，保留当前页；在前台恢复焦点时也核对时限。手动“刷新本页”重新查询，不会自动轮询或按本机时间声称岗位已撤回。这是展示上限策略，并非招聘截止时间或岗位核验日期。已有页面不支持服务器即时撤回；浏览器挂起期间无法执行代码，计时器恢复或焦点返回后再清理。浏览器以外的客户端不受此策略控制。

运行 `node --test scripts/catalog-display-window.test.cjs` 可在无数据库、无网络的情况下，以合成响应和可控时钟复现展示到期、页签恢复、刷新与拒绝路径。该测试不是 MySQL 或真浏览器验收。

## 一条命令判断该从哪里排查

在隔离试点主机运行 `node scripts/catalog-doctor.cjs 18081`（Node 22+；省略端口为 18081）。只访问固定的 IPv4 环回地址，不传账号、不读岗位、不走代理、不跟随重定向，也不会轮询或自动重试。

工具依次检查 `/healthz`、`/readyz`、`/catalog/`；遇异常即停，每次请求最多等待 6 秒。`/readyz` 会让服务端对授权视图做一次只读检查，但不向工具返回岗位数据。退出码：0 三项就绪；2 参数错误；3 本机连接、传输或超时；4 目录繁忙；5 服务明确报告目录不可用；6 数据库读取就绪、浏览入口关闭或缺失；7 返回内容与预期不符。不要用高权限账号规避 5，也不要把 0 当作真实浏览器、数据库内容、授权有效性或上线验收。

回归：`node --test scripts/catalog-doctor.test.cjs` 使用临时环回 HTTP 服务、合成响应和真实 CLI 子进程；不启动或修改 MySQL。

### Java 客户端如何判断读到的是完整的一页

`CatalogClient.page` 使用数值型 `/v1/jobs`，不接受浏览器接口的字符串 ID。服务必须以 UTF-8 JSON 返回明确的 `items` 和 `nextAfter`，明确写 `null` 才表示最后一页。岗位 ID、游标均须为正的 64 位整数；枚举必须使用名称，字符串字段不得是数字、纯空白或超过字段长度。字段顺序不限，重复、缺失、多余字段及异常翻页均会拒绝整页。客户端不会补猜 ID、默默跳过一行、保留半页、自动重试或回退直连数据库。调用方应区分“读取失败”和成功返回的空列表，勿将异常显示成“没有岗位”。此检查约束传输格式，不证明岗位来源真实，也不是身份验证。

本机合成回归：`sh ./mvnw -Dtest=CatalogClientContractTest,CatalogServerTest,CatalogBrowseTest,CatalogCapacityTest test`。这些测试使用临时环回 HTTP 和合成响应，不需要 MySQL，不代替真实库和授权视图的验收。

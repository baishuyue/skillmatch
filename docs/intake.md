# 每日岗位采集：仅限已获授权的企业看板

本模块把岗位**线索**放入隔离待审区，不写入 `jobs`，不代表企业已核验、职位仍在招聘或可用于推荐。未配置任何真实来源、真实凭据或定时任务。桌面端、目录服务和启动脚本均不调用采集器。

## 可以接入什么

- [Greenhouse Job Board API](https://docs.greenhouse.io/job-board.html)：按企业的 board token 获取岗位清单。限定 `boards-api.greenhouse.io`，只接受官方默认岗位页域名、同看板路径和一致的岗位编号。使用 `updated_at`，即来源**更新时间**，不是首发时间。
- [Ashby Job Postings API](https://developers.ashbyhq.com/docs/public-job-posting-api)：按企业的看板名读取职位。限定 `api.ashbyhq.com`，只接受 `isListed=true` 以及官方岗位页域名、同看板路径和 UUID；采用 `publishedAt`，即来源**发布时间**。
- 两个接口描述的是本企业招聘看板用途；能读取不等于获得聚合、转载或商业使用权。[Ashby 客户条款](https://www.ashbyhq.com/resources/terms)也不是授予本项目对任意企业数据的许可。请事先核验平台和企业授权范围、用途、保存期限、撤回方式与限流要求，保留原始授权凭据；配置文件的授权编号只是人工登记，不会验证协议真伪。
- 不接受任意网址、自定义域名、会话登录、搜索引擎结果、附件、正文 HTML 或简历。无明确授权的招聘站点不采集；不获取个人联系方式，不调用应聘接口。适配器只提取最小元数据，检测常见垃圾广告、链接和联系字段，文本过滤不是完整的鉴伪或隐私检查。

## 无需网络和数据库的预览

JDK 21，在已构建的仓库根目录运行。以下快照是临时合成的回归数据，不是正在招聘的证据；`--preview` 只读本地常规文件，不使用数据库，不访问任何看板。

```bash
snapshot=$(mktemp)
cat > "$snapshot" <<JSON
{"jobs":[{"id":123,"title":"测试开发工程师","location":{"name":"广州"},"updated_at":"$(date -u +%FT%TZ)","absolute_url":"https://job-boards.greenhouse.io/example/jobs/123"}],"meta":{"total":1}}
JSON
java -cp target/skillmatch-1.0.0-shaded.jar com.dgut.skillmatch.intake.IntakeMain \
  --preview GREENHOUSE example 示例企业 "$snapshot"
```

输出一条 JSON：`status=PREVIEW_ONLY`、`received=1`、`accepted=1`、`rejected={}`、`sha256` 为原始 JSON 字节散列。替换为企业已授权导出的 JSON 可先核对统计，不会发布岗位。预览不跨源去重；跨源归并只发生在数据库视图。

## 独立库、账号和授权清单

1. DBA 在隔离的 MySQL 8.4 测试环境执行一次 [intake-v1.sql](../src/main/resources/sql/intake-v1.sql)，仅新增 `intake_run`、`intake_job` 和 `intake_review_queue`。不要改动启动用的 `sql/schema.sql`。首次迁移前备份并核对同名对象；重复运行不会修复结构漂移。试用审核桥时应按其文档部署到同一隔离 schema；切勿向正式岗位库回灌演示数据。
2. 由 DBA 在本机设置专用账号 `skillmatch_intake` 和随机密码，限制连接只来自回环地址。以下为示例，**不要**授予该账号建表、删除、审核、发布或其他业务表的权限：

```sql
GRANT SELECT, INSERT, UPDATE ON skillmatch_intake.intake_run TO 'skillmatch_intake'@'localhost';
GRANT SELECT, INSERT ON skillmatch_intake.intake_job TO 'skillmatch_intake'@'localhost';
```

3. 在受控、只读的外部配置目录建立 `boards.json`。下例仅说明格式，**来源虚构、授权日期已过期**。每个来源单独登记，必须有可回查的授权编号和 UTC 有效期（含当日，距今不得超过 90 天）。企业名来自经核验的配置，接口不会证明用人单位身份。最多 10 个看板，不允许重复。

```json
[
  {"provider":"GREENHOUSE","board":"example","employer":"示例企业","approvalRef":"EXPIRED-001","approvedThrough":"2000-01-01"},
  {"provider":"ASHBY","board":"example","employer":"示例企业","approvalRef":"EXPIRED-002","approvedThrough":"2000-01-01"}
]
```

4. 仅在获准的独立工作进程配置环境变量 `SKILLMATCH_INTAKE_DB_NAME`（`skillmatch_intake` 或 `skillmatch_test` 前缀）、`SKILLMATCH_INTAKE_DB_PASSWORD`、`SKILLMATCH_INTAKE_DB_PORT`（默认 3307）。MySQL 固定为 `127.0.0.1`，要求 TLS 加密；不提供远程身份校验或公网部署。勿将凭据放入仓库或命令行，不加载桌面 `.env`。只有明确设置 `SKILLMATCH_INTAKE_ENABLED=YES` 后 `--sync` 才可用。
5. 操作员核验授权后才可手动运行 `java -cp target/skillmatch-1.0.0-shaded.jar com.dgut.skillmatch.intake.IntakeMain --sync /etc/skillmatch/boards.json`。标准输出逐源发出 JSON 回执；退出码 0 仅表示运行完成或同日已成功执行，1 表示至少一个来源失败、过期或未完成，2 表示参数、清单或预览文件非法。零条通过筛选也可能为 0，不能把运行成功理解成“有新岗位”。
6. [服务模板](../scripts/intake/skillmatch-intake.service.example)和[定时模板](../scripts/intake/skillmatch-intake.timer.example)只是样例，不会自动安装或启用。经批准后另行配置低权限用户、可读 JAR、仅属主可读的环境文件、授权清单及系统定时器。默认每日 UTC 01:10（北京时间 09:10），随机错峰最多十分钟，不补跑。禁用定时器并关闭环境开关即可停采；撤回来源时还须禁用相关授权清单、由 DBA 立即将该源的待审批次 `approved_through` 置为过期，并处理已复制的草稿。仅删除配置不会即时清除历史记录。

## 如何看数据

```sql
SELECT source_key, business_day, fetched_at, status, received_count, accepted_count,
       rejected_counts, failure_code FROM intake_run ORDER BY id DESC LIMIT 20;
SELECT source_key, employer, title, location, source_url, reported_at, fetched_at,
       approved_through, duplicate_count FROM intake_review_queue
ORDER BY fetched_at DESC, run_id, external_id LIMIT 50;
```

- 每个来源、每个 UTC 自然日先预约一次，再串行访问。每日一次不是滚动 24 小时内保证只调用一次。并发或重复启动不会重复入库；只进行一次应用级请求，不翻页、不跟随重定向、不自动重试。单源最多 4 MiB、2,000 条；Greenhouse 的 `meta.total` 必须等于实收条数；Ashby 须是支持的版本；显式分页、截断、错误、非法结构或同一 ID 对应矛盾有效内容时整批失败。顶层或 `meta` 内的 `hasMore`、`partial` 必须省略或为 JSON 布尔值 `false`；字符串、数字和 `null` 不代表完整。`next`、`nextPage`、`nextCursor`、`continuationToken` 只接受省略或 `null`。存在 `meta` 时必须是对象。从这些信号无法确认完整的空页按 FORMAT 失败，不以它替换上一有效待审快照；确实完整的空页仍会撤下旧候选。无法识别上游未声明的不完整快照。
- 每个 READY 批次满足 **收到数 = 通过元数据检查数 + 各拒绝原因计数之和**。每条只记首个失败原因：`UNLISTED` 未公开，`ID` 编号无效，`LINK` 非规范岗位链接，`TIME` 来源时间无效，`FUTURE` 未来时间，`STALE` 超过 90 天，`METADATA` 字段缺失、过长或疑似垃圾信息，`DUPLICATE_ID` 同批完全重复，`CONFLICTING_ID` 同号另有无效或已撤下的记录。计数和摘要可用于审计，不保存原始 JSON；确需复核原文时应由获得授权的数据持有者比对散列。
- `business_day` 是预约日。READY 的 `fetched_at` 是本批入库时间，其他状态仅为尝试时间，均为 UTC。状态 RUNNING/FAILED 不改变上一完整快照；同日再次运行会返回 INCOMPLETE_PRIOR，并发失败或意外退出时需人工核对，不自动抢跑。失败原因分 FETCH、FORMAT、STORE，日志不打印原始异常数据。数据库完全不可用时可能没有回执落库，要同时监测进程退出码。
- 待审区只取每个来源最新 READY 且仍获授权的批次，距入库最多 36 小时，来源时间距今最多 90 天；新完整空快照立即撤下旧候选。授权日期、来源时间和本地时效都**不是**雇主招聘截止日期。失败时短期保留上一个有效快照不代表仍在招，审核前应重查源站。失效仅影响视图，不自动物理清除。上线前必须配置到期清理和撤回流程。
- 企业、标题和地点经 Unicode NFKC、空白及大小写归一后取 SHA-256，视图只展示同指纹中来源时间最近的一条。`duplicate_count` 包含本条，原始来源均保留在 `intake_job`。同名同地职位可能是不同编制，异名也可能是同岗；这只是人工复核辅助，不是唯一岗位真实性证明。接受数为原始记录数，不等于去重后计数，也不等于在招数。
- 人工核实原链接、企业授权、人数、工作内容、任职条件、工作地点、报酬和招聘有效期前，不得进入公开岗位或推荐系统。此接入不推断技能、薪资、学历、热度或录用概率。

## 验证

`./mvnw -Dtest=IntakeAdapterTest,IntakeMySqlTest test` 使用独立 MySQL 测试库和合成数据。测试覆盖离线入口、两种格式、回环 HTTP、重定向与限流拒绝、过期和部分响应、并发预约、失败与空快照、跨来源归并及撤权回滚。未验证真实企业看板、商业许可、生产数据库或系统定时器运行。

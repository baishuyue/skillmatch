# 有授权的数据快照：只进研究库，不作为在招岗位

这是一次性、离线的接入流程。与[企业看板日更](intake.md)分开：不抓网页、不自动调度、不连接桌面或正式岗位库。数据只用于核对任务描述和盲评设计。**可复用数据不等于岗位仍有效、适合中国校招或已获得真实雇主合作**。

## 第一批来源和证据

- 来源 **Karriere.NRW — Landesamt für Finanzen NRW, Ministerium der Finanzen des Landes NRW / Open.NRW**；[数据集](https://ckan.open.nrw.de/dataset/stellenangebote_des_stellenmarkt_nrw_1568013545)，[dl-de/by-2-0](https://www.govdata.de/dl-de/by-2-0)。SkillMatch 对原数据做了筛选、字段缩减及重命名、格式与时区转换；无官方背书。副本应附完整来源、数据集 URI、许可名及链接、改动说明。此许可仅针对所核验数据，不延伸到其他网站、简历或个人联系方式。
- [官方接口说明](https://karriere.nrw/karriere.nrw-opendata-api.pdf)。首次样本为 [Informatiker 搜索](https://api.karriere.nrw/v1.0/opennrw/suche?text=Informatiker)的一页，2026-12-14 06:37:21 UTC 观测；10 个结果中仅取 4 条与详情页 UUID、标题及日期相符的记录，涉及 3 家机构。不分页，无随机抽样，不能代表整体市场。其余 6 条是未选取，并非都被质检拒绝。
- 来源公布日为当地 12 月 9–10 日，截止日为 2027 年 1 月 4–10 日。地点取自检索页，只说明来源记录，可能是机构所在地。1 条的检索地点、标题及原文工作地彼此冲突，设为 `LOCATION_CONFLICT` 后，研究视图剩 3 条；这 3 条也仍需核实。没有推断技能、学历或在招状态。未发布或启用日更。
- 这次测试在独立 MySQL 8.4.13 实例与专用账号上完成，重复导入不新增行。研究记录 4 条（含隔离 1 条），公开审核队列 0 条，该库不建 `jobs`。检索页、最小数据、权属清单的 SHA-256 依次为：
  - `47c5d8b49f752a285a6576f71fd4c6bac08ce45519b5d55365dfa4910039081e`
  - `06a6af7f04831b173e6e29f40baba4d3d6ab51bc3015dc6e6fee3ebfbd49afad`
  - `022dd92fb0af7154d71be22c07aa976079cc13930e9029e165469b8b65d23347`

原文、联系人及真实样本不提交到仓库；哈希用于与当时受控副本核对，重取页面不能保证相同。上述实测不包含真实的独立人工评分，也不代表推荐效果有提升。

## 1. 生成并复核最小输入

在有权处理数据的隔离环境使用 Python 3.10+。经操作员检查当前许可、官方详情和每条记录后，从本地搜索页只抽取指定的 1–10 个 UUID。使用实际 UTC 获取时间和内部授权复核截止日（UTC 含当日，最多 90 天，并不是开放许可本身的截止日）。文件和输出目录位于仓库之外。

```sh
python3 scripts/intake/prepare-nrw.py "$SEARCH_JSON" "$NEW_PRIVATE_DIR" \
  --observed-at "$ACTUAL_UTC" --through "$STOP_DATE" --ids "$REVIEWED_UUID"
java -cp target/skillmatch-1.0.0-shaded.jar com.dgut.skillmatch.intake.CuratedMain \
  --check "$NEW_PRIVATE_DIR/manifest.json" "$NEW_PRIVATE_DIR/jobs.json"
```

[辅助脚本](../scripts/intake/prepare-nrw.py)不访问网络，也不负责确认许可、详情和字段冲突。准备文件时必须保留同目录的署名文件。预览不会连库，仅读取两个有大小限制的本地常规文件：

- `manifest.json`：仅 `sourceId / approvalRef / scope / approvedThrough / datasetUrl / licenseId / licenseUrl / itemPrefix / sourceZone / attribution / payloadSha256`。固定用途 `PRIVATE_RESEARCH_ONLY`；数据集、许可和逐条链接前缀均为 HTTPS。实际授权文件留在受控系统；登记号和哈希都不是授权本身。
- `jobs.json`：UTC 时间 `observedAt`（不超过 36 小时）和 `jobs`。每条仅含 `id / title / employer / location / reportedAt / closesAt / url`。URL 必须由前缀和编号直接拼合。来源公布日与截止日是原始 YYYY-MM-DD，后者允许 null；源时区按清单读取。禁止额外字段（含个人联系方式）。存储前沿用原采集元数据清洗与指纹规范。重复编号、来源不符、原文被改动、日期异常等整批拒绝。未取得许可的来源不得作为新清单接入。
- NRW 准备脚本按原始日历日期处理：来源明确给出 `deadline: null`，输出 `closesAt: null`（截止日未知），不补日期、不据此判断在招。字段消失、空串、无效日历日期或截止日在公布日前，整批停止且不创建输出目录。已过的真实截止日保留；Java `--check` 仍负责完整的采集时窗、日期上限、权属清单与载荷一致性检查，准备成功不等于通过复核。
- 名称、城市等文字需要人工确认不存在个人信息。**复核人员独立核对**后，将经批准清单文件的 SHA-256 通过进程受控配置下发为 `SKILLMATCH_SNAPSHOT_PIN`；不得从运行时输入自动更新信任值。这里只防止复核后替换，无法核实许可真伪或阻止已控制运行环境的人自行批准。

## 2. 建独立库、导入及隔离

DBA 仅在专用本机隔离实例新建 `skillmatch_snapshot`，不建演示表或用户数据。按顺序执行本版本 [intake-v1.sql](../src/main/resources/sql/intake-v1.sql)、[intake-snapshot-v1.sql](../src/main/resources/sql/intake-snapshot-v1.sql)。不要在现有招聘库执行。专用本机账号随机口令通过安全配置系统提供，目录服务等不得持有；仅授予：

```sql
GRANT INSERT ON skillmatch_snapshot.intake_run TO 'skillmatch_snapshot'@'localhost';
GRANT INSERT ON skillmatch_snapshot.intake_job TO 'skillmatch_snapshot'@'localhost';
GRANT SELECT, INSERT ON skillmatch_snapshot.snapshot_rights TO 'skillmatch_snapshot'@'localhost';
GRANT SELECT, INSERT ON skillmatch_snapshot.snapshot_dates TO 'skillmatch_snapshot'@'localhost';
```

固定连接 `127.0.0.1` 与上述数据库、账号，要求 TLS 加密；默认端口 3307，可由 `SKILLMATCH_SNAPSHOT_DB_PORT` 设置。仅进程环境需要专用口令 `SKILLMATCH_SNAPSHOT_DB_PASSWORD` 和已批准的 PIN。不自动读取桌面 .env，不提供远程认证。

```sh
java -cp target/skillmatch-1.0.0-shaded.jar com.dgut.skillmatch.intake.CuratedMain \
  --stage "$NEW_PRIVATE_DIR/manifest.json" "$NEW_PRIVATE_DIR/jobs.json"
```

成功返回 `STAGED_RESEARCH_ONLY`，同文件再次执行返回 `ALREADY_STAGED`，`checked` 始终为核对条数而不是新增数。一个事务插入权限收据、分机构的 `intake_run`、`intake_job` 和日期表。相同来源与机构每日最多一个批次，不接受同日不同载荷替换；批次是研究快照、不可视为最新全集，不同快照不可混合计算人数。SQL 出错先检查回执，不盲目重试。生产用途需另行访问控制、撤回与留存评审。

由独立复核人员在开放研究视图前，按批次及编号登记地点冲突、撤回等，不能让加载进程写入此表。必要时整批撤回：由 DBA 在 `snapshot_rights` 将相应记录的 `approved_through` 改到已过期日期。控制原始表权限；研究人员只读 `snapshot_research`。定期清理过期数据及副本，视图隐藏不等于已物理删除。

```sql
-- 用本批已核对值绑定参数，下列为示意，不能把这个示例当作审核结论。
INSERT INTO snapshot_hold(payload_sha256, external_id, reason) VALUES (?, ?, 'LOCATION_CONFLICT');
SELECT source_dataset, license_id, license_url, attribution, source_zone, source_observed_at,
       external_id, employer, title, location, source_report_date, source_close_date, timing, source_url
FROM snapshot_research WHERE payload_sha256 = ?;
```

`source_report_date`、`source_close_date` 才是原始日期；兼容字段 `reported_at` 仅为当地日开始时刻转 UTC。进入截止日本身即显示 `DEADLINE_DAY_OR_PAST`，而不是推定截止小时；无截止日、样本已旧会提示不确定，其他均是 `STILL_UNVERIFIED`，不作仍在招聘的断言。复现合成测试用 `sh ./mvnw -Dtest=CuratedMainTest,IntakeMySqlTest test`，需配置隔离测试库。

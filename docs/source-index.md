# 招聘来源索引：线索和岗位分开

这是供内部核验的**网址目录**。一条是一次对来源页面的人工观察，不是一条可投递岗位、面试机会或转载授权，不参与学生搜索、推荐或市场统计。本工具只读取人工整理的本地 JSON，不请求网站、自动投递或写入业务库；私有研究快照、招聘正文和账号信息不要放入 Git。下列公开许可的最小引用清单例外。已授权的岗位快照和独立证据要求另见[岗位快照](curated-snapshot.md)。

## 在桌面核对岗位数

学生登录后在「岗位库」点「官方招聘线索」可单独查阅甲辰计划的公开链接，按编号、地点或提供方筛选。关闭窗口返回原查询，线索不会混入岗位、收藏、订阅、导出和推荐。可申请状态、名额及待遇以原文为准。此入口不读取私有来源库，也不展示管理对账或导入操作。

管理员进入「岗位管理」可看到库内总数、其中多少是演示岗位、各状态及筛选后条数。全新演示库含 13 条内置岗位（发布 10、草稿 2、归档 1），实际以数据库即时计数为准。**另**点「来源核对」可按编号、地点或提供方查找 13 条来自甲辰计划的公开引用，选中后能复制原文链接。这两组数值相同但不是同一批记录。引用不写入 `jobs`，不生成推荐，不会覆盖已有账户、岗位或操作记录。

- 2026-12-16 09:49（北京时间）对照[官方在招页](https://weloveinterns.org/positions/)及[源仓库](https://github.com/lazyparser/weloveinterns/blob/83b5f4a21d42851fc1ab933f8944982a355ab95e/open-internships.md)。网页标在招 15，另有已满 1（BJ18）。A180 原文两处地点表述不一致、B179 缺工作地点，暂不纳入；K185 和 K184 只有待补信息，网页未计入。其余 13 条：远程 4、合肥 2、北京或深圳需核对具体项目 7。部分为全职或应届方向，并非全部适合实习。K181–K183 原文无实习费，H177、H178 无保底实习费。未把签约单位地址当作办公地。
- 这是重新查阅公开来源的[随包清单](../src/main/resources/intake/jiachen-references.json)，不是此前 59 个私有索引网址的搬运，也不与此前 5 项研究记录相加。原文及改编清单按 CC BY-SA 4.0 使用，导出或分发须保留[署名和改动说明](../src/main/resources/intake/NOTICE.txt)。摘要仅用于核对文件完整性，不是数字签名、投递保证或企业合作证明。
- 实时名额和明确申请截止日未核实；所有记录均为 `UNKNOWN`，不推断技能等级、学历、薪资或发布日期。即使页面列出开放数量也不可视为剩余名额。复核当日可在隔离来源库按下文导入，超过 72 小时保留只读快照并提示复核，禁止用改时间戳代替重新查阅。管理员弹窗不直接访问隔离库或拉取网站。每次更新须同步替换已复核的清单、署名说明及校验摘要，重新构建后生效。
- 已有隔离来源库可运行 `java -cp "$jar" "$entry" --summary` 按单岗、公告、渠道及状态对账，计同一 URL 的最新观察，不受明细页 200 行上限影响。该命令只给汇总，不返回个人或招聘正文。没有隔离库时，桌面照常可用。

## 数据和状态

在每次导入前，核对原始发布者、页面范围、使用限制与时间；不允许保留引用时跳过该源。只记录第一方公开页面的必要书目字段，未经许可不收集职位正文、薪资或个人信息。受限平台可只记录官网政策入口，不镜像职位。链接中的广告参数、签名、跟踪码和联系方式必须人工剔除，不能因程序未拒绝便认定为公开链接。程序不代替来源、权利、页面时效和脱敏核验。

输入为 UTF-8 数组，1–200 个对象，最多 512 KiB。以下为**虚构格式示例**，实际使用时须按真实查阅时刻重录，不得沿用示例。

```json
[{"url":"https://example.org/careers","source":"示例公司","title":"公开校招入口",
  "kind":"CHANNEL","sector":"MULTI","checked_at":"2026-12-14T07:00:00Z",
  "status":"UNKNOWN","location":null,"deadline":null,"note":"只确认入口，没有可靠的岗位截止时间。"}]
```

- `url` 仅支持已核验的 27 个 HTTPS 域名及甲辰计划特定岗位锚点（仅 https://weloveinterns.org/positions/#编号 ），程序不解析 DNS、跟随跳转或联网。增加域名应先核验来源与限制并显式扩展清单。示例域名仅可预览、不可写库。对直接 HTTPS 地址，保留有意义的页内锚点、路由和查询参数。一次输入内按小写域名、默认 443 端口和规范化路径去重；同网址不同元数据报错，不会自动识别跨站或不同链接转发的同一岗位。相同链接有多个岗位时保留为一条 `CAMPAIGN`，不要构造虚假锚点。
- `kind` 为 `POSITION` 单岗页、`CAMPAIGN` 招聘项目或多岗公告、`CHANNEL` 入口或平台政策；`sector` 为 `INTERNET` 互联网、`ROBOTICS` 机器人、`MANUFACTURING` 制造业或 `MULTI` 综合，不重复计算。
- `checked_at` 为实际核验时间（UTC，精确到微秒以内，近 72 小时）；`location` 和 `deadline` 可不填或为 null。截止日为中国本地日期 YYYY-MM-DD，小时、招满即止等限制需另写在短注 `note` 中。来源/地点至多 100 字，标题/短注至多 120 字。
- `status` 为 `UNKNOWN`（截止未知、可投性未核验或可能提前停止）、`CLOSED`、`RESTRICTED` 或 `OPEN`。后者要求已逐条核对明确申请窗口、记录证据短注，截止日晚于查阅当天且不是入口页；**只反映当时发布的窗口，不证明有剩余名额**。
- 读视图 `source_index` 只认同一链接最后一次观察。到截止日（不等待当天结束）或已过期标 `DUE_OR_PAST`，超过 72 小时标 `RECHECK`，有效窗口标 `WINDOW_LISTED`；`CLOSED` 和 `RESTRICTED` 不会自动恢复。原观察永久留在表中直至管理员依来源许可、留存及撤回要求清理。不要使用过时导出的 JSON 判断当前开放状态。

## 本机部署与验证

仅在隔离、可丢弃的 MySQL 8.4 试点实例创建 UTF-8 库 `skillmatch_sources`。用数据库管理员在该空库执行 [source-index-v1.sql](../src/main/resources/sql/source-index-v1.sql)，**不执行**演示库、用户或岗位初始化脚本。为本机创建两个随机独立口令的专用账号，最小授权如下；视图要求安装者保持基表读取权。工具固定本机回环地址，要求 TLS，不读取桌面端连接配置。

```sql
GRANT INSERT, SELECT(link_sha256,checked_utc,evidence_sha256)
  ON skillmatch_sources.source_observation TO 'skillmatch_sources'@'localhost';
GRANT SELECT ON skillmatch_sources.source_index TO 'sm_sources_reader'@'localhost';
```

打包后用 JDK 21 运行。先检查并由操作员确认文件与摘要，再在单独进程中设置 `SKILLMATCH_SOURCES_PIN`（审核通过的文件 SHA-256）和 `SKILLMATCH_SOURCES_DB_PASSWORD`（写入账号），读取进程只需 `SKILLMATCH_SOURCES_READER_PASSWORD`。两者可用 `SKILLMATCH_SOURCES_DB_PORT` 指定端口，默认 3307。不要把口令粘贴进命令行、日志或源码。

```sh
jar=target/skillmatch-1.0.0-shaded.jar
entry=com.dgut.skillmatch.intake.SourceIndexMain
java -cp "$jar" "$entry" --check private-references.json
java -cp "$jar" "$entry" --index private-references.json
java -cp "$jar" "$entry" --list ALL
java -cp "$jar" "$entry" --list ROBOTICS
```

检查摘要只绑定输入字节，不授予任何转载权。写入为批事务；同一网址、同一观察时刻重放不增行，同一键但信息冲突则整批回滚。新的观察追加，不修改历史。命令发生数据库错误时请先对账，勿假定提交失败。读取每次输出一个 JSON 对象，至多 200 个链接；若 `truncated=true`，完整对账用 `--summary` 在只读视图按 `reference_kind, sector, timing` 分组，不用截断列表计总数。入口、公告、单岗分别统计；均不可加到正式岗位数。验证：`sh ./mvnw -Dtest=SourceIndexTest test`（使用项目独立测试库和合成记录）。

## 2026-12-14 云端查验

- 独立 MySQL 8.4.13 实测写入 59 条引用，重放新增 0。34 个单岗链接按归类分布为互联网 17、机器人 11、制造业 6，另有 14 份招聘公告和 11 个渠道。6 个单岗只核验到雇主官方搜索索引；只有 1 个单岗和 4 份公告列出未到期报名窗口。公告中的窗口不保证每一个职位仍有名额。
- [BOSS 直聘协议](https://about.zhipin.com/agreement?id=registerprotocol)、[智联招聘法律声明](https://special.zhaopin.com/sh/2009/aboutus/law.html)及[实习僧协议](https://www.shixiseng.com/rule)均未提供本项目可直接使用的商业采集与入库许可；这三家只记录授权核验渠道。[北京数据目录](https://data.beijing.gov.cn/zyml/ajg/srlsbj/466e22a6b0314b4298864dcfb1a50803.htm)标为无条件开放，但 API 需要登录取得标识码，目录数量不是在招数。
- [甲辰计划官方岗位页](https://weloveinterns.org/positions/)的 5 条开放许可样本另存于大陆实验研究库。云端 MySQL 实测 +5、重放 +0、重启后 5 条逐项一致。源文字采用 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)；字段缩减，保留出处，后续对外分发改编数据须相同许可。3 条远程实习无实习费、2 条合肥实习无保底费用。官方页面仍列出，逐条未核验在招，发布日期和截止日均留空，不走正式发布。[台北 13 条样本](tw-research.md)存放于另一个研究库，也不计入大陆岗位。

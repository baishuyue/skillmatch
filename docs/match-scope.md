# M1a：先核对岗位能否参与匹配，再统计技能

这里只验证合成快照，不是线上推荐或授权系统。既有公开目录仍只返回六列。测试代码不读取学生表、简历或岗位正文，不写推荐记录，不调用正式生成、预览、图谱或学习排序。桌面版、历史、提醒、导出、搜索、对比、AI 等路径**没有迁移**。

## 判定依据

[一次读取](../src/test/java/com/dgut/skillmatch/recommendation/MatchScopeSql.java)以未分页的 `catalog_public_jobs_v1` 为集合 C。单独核对匹配来源许可和单岗审批：来源、合约版本、发布回执与批准时间、岗位整行摘要、状态和 UTC 时效均须相符；到期瞬间已无效。岗位头、技能、专业按三类行分别读，避免两个多值关系相乘。空时也有时钟行，校验每行截止时间、总数、主子行 ID 和 JDBC 告警；合法空集必须只有一条时钟行。

[内存核对](../src/test/java/com/dgut/skillmatch/recommendation/MatchScope.java)再比较提前冻结的需求 SHA-256，仅保留通过者 M（M ⊆ C）。字段顺序见 `digest`：版本、来源、合约、公开字段、类别和资格条件、UTC 发布时间、技能与专业的组名、数量和按字典 ID 升序的明细。不使用关系表自增 ID。每项为单字节类型（s 文本、i 十进制整数、d 一位小数、n 空值）+ 四字节大端 UTF-8 字节数（空值 -1）+ 原值字节。不得把本次观察值回填为批准值。

只给真实 `EvidenceRanker.rank` 传 M 的技能和合成自评。资格和专业仅绑定审批，不参与本次打分。无技能仍保留，区间为空。完整读取但无授权是合法空集；缺表、缺词条、重复、截断或读失败不能当空集。输出前另取新快照，若时钟没有前进、成员或其凭据/内容不同，整批作废（SQLState 40001），不得沿用旧分数。它不消除复核后的时间窗口，也不保证抹除旧展示；当前态表不能识别两次读取之间撤销又原样恢复的回执。

## 复核

- **离线**：在已准备依赖的 JDK 21 环境运行 `mvn -o -Dtest=MatchScopeTest,MatchScopeSqlTest,EvidenceRankerTest test`。它验证 SQL 筛完后的合成输入、JDBC 行校验和真实计分，不验证数据库授权。
- **独立 MySQL 8.4**：仅在全新可销毁的隔离测试库，单独提取 [schema](../db/schema.sql) 中 majors、skill_categories、skills、job_categories、jobs、job_skills、job_majors 的建表语句（勿整文件执行），再装 [授权结构](../db/catalog-release.sql)、[六列视图](../db/catalog-public.sql)、[固定夹具](../src/test/resources/m1a-fixture.sql)。只在 2026-01-04 至 2035-01-01 前的 UTC 窗口使用。测试读连接须独立、干净、自动提交，隔离级别 READ COMMITTED 或 REPEATABLE READ；不用目录账号，不扩权。另用夹具写连接模拟变更。
- 同一测试包中调用 `MatchScope.rank(Map.of(11L, 2, 12L, 1), () -> MatchScopeSql.read(c))`。默认 C 为 101、102、104、105，M 为 101、102，各有两项技能、两个专业，区间均为 [67.1, 67.1]。只将 104 的匹配审核状态改为 APPROVED，两岗均应变成 [65.0, 65.0]；撤销 104 后重新生成应恢复前值。两次回调间撤销则不得返回任何部分结果。另测只改词条、换约、撤销展示、读取依赖不足和空要求的 105。

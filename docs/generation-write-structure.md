# 推荐写入关键结构：generation-write-v1

[GenerationWriteStructure](../src/main/java/com/dgut/skillmatch/database/GenerationWriteStructure.java) 只回答一个问题：给定已核验的元数据，推荐生成与写入链路依赖的关键结构（含[写入前权限检查](../src/main/java/com/dgut/skillmatch/service/GenerationWriteGuard.java)）与[标准库](../db/schema.sql)相符吗？它不连接数据库，不改启动检查，也不决定能否上线。

## 输入约定

- 同一隔离 MySQL 8.4 实例、同一库、采集期间无结构变更。版本使用严格的 `8.4.补丁号` 格式。来源未证实、权限或可见性不明、读取失败、截断或结果互相矛盾，必须传入空投影或将 `verifiedIsolatedMySql` / `complete` 置为假。**解释器无法从返回行数推断权限或完整性。**
- 后续采集器只取下列六表的结构。按库和表归属列、索引及外键；按键名分组前保留所有部件、原始序号和独立核对的部件数。需核对约束类型及有效性、组内一致性、索引与约束的对应关系、外键列与引用规则的对应关系。不能先按关心的列过滤复合键，也不能把 SQL NULL 转成 0、空串或可见。列投影可以只包含下列 18 列。
- 只使用返回的状态；不输出投影、表达式、默认值、原始异常或连接信息。这里没有实现采集器、命令行或线上探针。

## 判据

六张 InnoDB 基表都要有可见、非生成的自增 `bigint unsigned NOT NULL` 单列主键 `id`。主键及下列独立唯一键须为可见 BTREE、整列、顺序一致，不接受前缀或表达式替代。非主键及外键改名不影响判定。

| 表 | 另核对的列 | 独立唯一键 | 单列外键 → 同库目标表 id（删除规则） |
| --- | --- | --- | --- |
| users | username、role、status | username | |
| students | user_id、share_with_advisor | user_id | user_id → users（限制） |
| jobs | | | |
| recommendation_runs | student_id | | student_id → students（限制） |
| match_results | run_id、student_id、job_id、rank_no、match_level | (run_id, job_id) | run_id → recommendation_runs（级联）；student_id → students、job_id → jobs（限制） |
| audit_logs | user_id | | user_id → users（置空） |

列比对类型、可空性、EXTRA、排序规则和列默认值，包括枚举顺序、共享默认关闭、排名和审计用户允许为空。外键更新均限制；InnoDB 的 NO ACTION 和 RESTRICT 等价。不以外键总数判定，专业、岗位分类关系不在本次要求内。

`GENERATION_WRITE_STRUCTURE_MATCH` 只表示上述范围匹配。其余固定状态均须暂停核对：`HOLD_METADATA`、`HOLD_TABLE`、`HOLD_COLUMN`、`HOLD_INDEX`、`HOLD_FOREIGN_KEY`。另有 `HOLD_INDEX_NOT_VISIBLE`：形状匹配但缺可见访问路径，**不可见唯一索引仍能约束写入**。

不覆盖其余写入列（如 DECIMAL、JSON）、触发器或 CHECK、版本迁移、时间设置、岗位目录、实际权限或业务行。尤其是结果的 (run_id, job_id) 唯一并不保证结果与所属推荐批次的 student_id 一致。

独立复跑：`mvn -Dtest=GenerationWriteStructureTest test`（Java 21，合成结构，不需要数据库）。

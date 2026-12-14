# 把待审信息变成封存草稿（MySQL 8.4 试点）

**不等于发布。** 只有人工核实后的记录才写入同一隔离库的 `jobs`，状态为 `DRAFT`、`published_at=NULL`。它不参与推荐、学生岗位库和只读目录。导入器只写候选，不能调用审核过程；操作员只能调用两个指定过程，没有直接读写表的权限。试点不提供解封或推广到生产库的命令。

## 安装边界

1. 使用全新的、仅含合成数据的本地隔离库，例如 `skillmatch_test_review`。需要已有基础表、字典和可用于审核的启用中管理员，以及同库的 [intake-v1.sql](../src/main/resources/sql/intake-v1.sql)。**不要**在已有库执行 `db/schema.sql`，它会选择默认数据库并删除表。不要让桌面端或导入器持有该隔离库的全库权限。若本库只有摄入表、不具备上述条件，就停在待审队列。
2. 先备份。在一次性的专用迁移会话中核实 `SELECT DATABASE(), VERSION();`，以该隔离库的**专用架构所有者**（非 root、非审核员，不授予跨库权限）在仓库根目录用 MySQL CLI 执行一次 `SOURCE src/main/resources/sql/intake-review-v1.sql;`。需要存储过程、视图、触发器、索引、外键、锁定读取和表级写入权限；保留有效的 DEFINER 账号并禁止业务方借用。若服务器策略不允许创建触发器，请停止安装，不要取消检查或扩大运行账号权限。DDL 不原子，失败时不发放审核权限，恢复备份或重建独立试验库。桌面应用启动不执行此迁移。
3. DBA 为每位操作员建立独立的本机 MySQL 账号，强制 TLS，用户名格式 `sm_review_` 加 1–22 位小写字母、数字或下划线。使用密码管理器，不共享、不使用匿名、代理登录或同名异主机账号。授权依据为连接的 `USER()`（仅 localhost / 127.0.0.1）与数据库中的启用映射，以及每次调用时的 `users.role='ADMIN' AND status='ACTIVE'`，不接受调用者传入身份。数据库账号与业务身份必须由 DBA 核实为同一人。禁用映射、禁用业务账号或撤销 EXECUTE 后不再允许后续调用。

以下为隔离库示意。替换库名、已建的个人账号和已核实的管理员 ID。只授两个 EXECUTE，不授其他例程、视图、表、建表或代理权限：

```sql
USE skillmatch_test_review;
INSERT INTO intake_operator(principal, admin_id)
  SELECT 'sm_review_alice', id FROM users
   WHERE id = 42 AND role = 'ADMIN' AND status = 'ACTIVE';
-- 必须恰好新增 1 行，否则停止。
GRANT EXECUTE ON PROCEDURE skillmatch_test_review.intake_review_list
  TO 'sm_review_alice'@'localhost';
GRANT EXECUTE ON PROCEDURE skillmatch_test_review.intake_stage_draft
  TO 'sm_review_alice'@'localhost';
```

## 审核一次

使用独立、自动提交、无活动事务的 MySQL 连接：

```sh
mysql --ssl-mode=REQUIRED --host=127.0.0.1 --port=3307 --user=sm_review_alice -p skillmatch_test_review
```

```sql
CALL intake_review_list(0, 50);
```

三个结果集依次是可审核候选、可用岗位类别和启用技能。参数为从 0 开始的偏移量、每页 1–100 条。翻页不是一致性快照。认准原链接、来源标识、授权凭据编号、校验时间和 `review_token`，并检查 `sealed_job_id` 是否已存在。候选不表示来源已核实、仍开放、适合某个学生或可对外转载。重复组只显示代表行，不能根据重复次数推断热度。

- 仅接受当前有效的成功快照（36 小时内、来源时间 90 天内、完整计数、授权未到期、服务支持的官方链接）。来源写入的时间和回执使用 **UTC**；`jobs` 和业务审计的创建时间沿用 **UTC+8**。快照跨 UTC 日期、来源发生更新、超过桌面端名称/城市字段限制或无法准确表示城市时，宁可暂缓，不自行截断、猜测或强行填入。
- 核实雇主与来源、开放状态、转载或处理范围、城市、类别、学历、用工与办公方式、至少一项必需技能和等级依据。把核对依据保存在授权的独立审核记录内，传入其 `EV-…` 编号。若条件不明，不要用 ANY、BOTH 或默认等级代替未知。提交的是审核员原创单行摘要（20–2000 字符，无联系方式、外链或敏感数据），不是对页面正文的复制。
- 下例仅说明参数顺序；`@run`、`@external`、`@token`、`@category`、`@skill`、`@summary` 和 `@evidence` 必须根据上面真实核对的当前行、字典与记录填写，不能照搬示例选择。交互时不要拼接外部输入为 SQL；程序接入须绑定参数。

```sql
CALL intake_stage_draft(@run, @external, @token, @category, 'BACHELOR',
    'FULL_TIME', 'HYBRID', @skill, 3, @summary, @evidence, 'REVIEWED_DRAFT_ONLY');
```

这里的学历枚举是 COLLEGE/BACHELOR/MASTER/DOCTOR/ANY，用工是 INTERNSHIP/FULL_TIME/BOTH，办公方式是 ONSITE/REMOTE/HYBRID。技能等级 1–5 由审核人按证据映射，写入一项 REQUIRED，权重 1.0 仅为内部草稿初始值，不是雇主提供的权重。薪资、毕业年份、其他未知字段保持 NULL，不得推断为零或承诺待遇。

## 结果与异常

一次事务写入草稿、必需技能、`intake_draft_receipt` 和 `audit_logs`；任一环失败则回滚。回执保存原链接、来源时间、取数时间、授权编号、原始负载摘要、指纹、审核内容摘要、审核人、证据编号和审核时间。摘要用于一致性比对，不证明来源真实或人工判断正确。已提交但连接中断时，先核对回执，再按原参数重试。相同有效快照、同一人、相同审核内容返回同一 `sealed_job_id`，`replayed=1` 不重复写；新快照、既有来源 ID 变更、跨来源指纹相同或不同审核内容不自动覆盖。

若来源撤回、变更或过期，不可用旧令牌重新提交；等待新快照并从头核实。已封存记录只用于追踪，不能在当前版本重新发布或改写，需由后续具备撤回、复核、保留期和下架机制的版本处理。已有普通岗位仍走原管理流程。试点只在隔离库上线前验证，不能抵御拥有 DDL、管理授权或修改映射权限的数据库管理员。

回归：在专用测试实例执行 `./mvnw -Dtest=IntakeReviewIntegrationTest test`，动态创建并清理随机测试库与本地测试操作员。覆盖仅持 EXECUTE 的身份、撤权、条件缺失、过期与撤回、并发重放、审计故障整笔回滚、回执不可改写、导入草稿不进入匹配及普通岗位仍可单独发布。测试仅使用合成夹具，不会爬取招聘网站。

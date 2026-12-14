# 市场版技术决策：客户端不再直连数据库

## 现状与最小目标

基线 `63285a9` 的桌面 `AppContext` 创建数据库、DAO 与业务服务，Navigator、RecommendationPage、CompetitivenessPage 和 UserAdminPage 还有直接 DAO 读写。现有 managed 模式不等于服务边界；岗位 company_name 文本不代表核验后的企业身份。当前制品只用于隔离合成环境，不能直接分发给外部试点。

建议架构：签名 JavaFX → HTTPS → Java 21 + Spring Boot MVC 模块化单体 → 私网 MySQL 8.4。保留现有 Java 工作区，不为首个试点重写前端、不引入消息集群或独立搜索服务。在 Maven 划分 contracts、core、server、desktop；DAO、JDBC 配置和供应商凭据仅在服务端。可撤销会话通过 [Spring Session JDBC](https://docs.spring.io/spring-session/reference/configuration/jdbc.html) 管理。系统兼容证据见 [Spring Boot 要求](https://docs.spring.io/spring-boot/system-requirements.html)。

## 顺序、接口与退出条件

| 阶段 | 迁移与接口 | 可放行条件 |
| --- | --- | --- |
| 1：身份与边界 | 复用 AuthService / AccessService / 用户持久层；先封装 `POST/DELETE /v1/session`、`GET /v1/me`，服务端解析身份和访问范围。关闭公网注册；邀请、禁用、注销和撤权有明确行为。 | Windows 安装包和桌面依赖不含 JDBC、DAO、配置或演示种子；撤权后下一次请求生效。 |
| 2：已核验岗位 | 复用 JobService / JobDao 与需求字典；`GET /v1/jobs[/id]` 统一检查来源、审核状态、发布状态和有效期。运营可录入，独立审核后可见。 | 搜索、详情、订阅、排序和对比均看不到过期/未审核岗位；岗位下架后不接受新申请。 |
| 3：学生私人工作区 | `/v1/me/profile`、`/v1/me/tracker`、`/v1/me/compare`、`/v1/me/recommendations`。把学生、台账、推荐服务和 DAO 放入服务端；推荐响应说明版本、证据和失效。 | API 身份不接受客户端角色或学生 ID；对比只读。两账户的资料、历史和备注隔离；旧版本保存返回冲突，不覆盖新内容。 |
| 4：雇主端 | 企业、组织成员、岗位版本、审核与举报。按组织与角色管辖，发布者不能自审，有效期和重大修订重新走审核。 | 模拟两家企业和运营跑权限、下架、举报、申诉全链路。真实企业核验依据可追溯。 |
| 5：投递与收件箱 | `POST /v1/me/applications` 先展示接收方、字段和用途，明确同意后原子创建最小资料快照、凭据、站内事件。先站内文字，无群发、外链附件；明确撤回及后续处理。 | 幂等键不重复投递，收件仅限明确授权的对应组织；撤回阻止随后访问。私人手账不等于外部投递。 |

接口统一 /v1、稳定错误码、请求号和分页上限。教师授权必须绑定对象、用途、期限和可撤回，迁移完成前外部环境关闭。日志不记录简历、手账正文、消息、会话或供应商密钥。默认保留 v3，实验算法不得用于企业自动淘汰。

## 阶段与止损

- 建议节奏（以约两名后端、一名客户端、一名测试协作为前提，并非排期承诺）：第 1–2 周切分模块并跑通登录/搜索。第 3–6 周完成私人工作区和运营核验。第 7–10 周在验收通过的隔离环境模拟企业流程。第 11–14 周以后根据证据评审是否放量。
- 接入真实外部数据前：核查许可适用与数据处理责任、提供告知与撤回/导出/删除、允许的来源和字段、脱敏日志及事故值班；演练清空或恢复。未经验证继续使用合成数据。
- 受控试点门槛建议：至少两组隔离角色、50 并发、1 万有效岗位；搜索 p95 ≤500 ms、对比 ≤1 s、推荐 ≤3 s、5xx <0.5%。这是压测目标，不是实测。公开放量前测试目标峰值两倍持续 60 分钟，至少两周受控观察、无未关闭严重缺陷、Windows 真实安装缩放检查。
- 用 [Actuator/Micrometer](https://docs.spring.io/spring-boot/reference/actuator/metrics.html) 记录延迟、错误、连接池、候选量、回退比例与审核/撤回队列。按内测→5%→25%→100% 推广；发现错误展示私人数据、重复真实投递或未经授权共享立即暂停对应功能。
- 空白库起步，不导入演示账号。用 [Flyway 版本迁移](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/versioned-migrations) 单独执行；不把含 DROP 的 db/schema.sql 当更新脚本。先加后删，回填对数、对归属、对时间。[MySQL DDL 可隐式提交](https://dev.mysql.com/doc/refman/8.4/en/implicit-commit.html)，不要假设整批能回滚。
- 应用回退保持上一版兼容 API 和签名客户端，不回退到直连数据库的旧制品。备份在隔离环境恢复验证，[时间点恢复](https://dev.mysql.com/doc/refman/8.4/en/point-in-time-recovery.html)试点目标 RPO≤15 分钟、RTO≤2 小时；必须以实际恢复记录为准。

本文件是目标架构。当前另有[本机只读岗位目录试点](catalog-pilot.md)，只验证独立进程从隔离 MySQL 读取已发布岗位；桌面端仍直连数据库，尚未搭建完整服务端、托管数据库或生产网络。

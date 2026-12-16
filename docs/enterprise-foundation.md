# ADR：从单机演示到可撤回的校招试点

**决策状态：建议采纳。当前不放行公网。** 首轮只回答一个学生问题：“我看中了三份岗位，为什么先准备这一项？”验收看学生能否指出岗位原文、区分未填与不足，并给出一项可核对的下一步。不是验证录用概率。参见[首轮需求与竞品依据](market-pilot-prd.md)。

## 1. 基线与取舍

对照公开基点 `94ef62c`，本机交付快照的 Git 树为 `7e46456a1bc1d081b8255db6199afbc17cafb41f`。它合并了桌面导航、来源索引、推荐策略和管理员 AI 配置等改动。树号只标识下列起点，不代表后续提交或验收结果。

- [AppContext](../src/main/java/com/dgut/skillmatch/ui/AppContext.java) 仍让 JavaFX 持有数据库访问能力。“受管模式”、隐藏菜单、本机 DPAPI 都不是跨用户的服务端隔离。
- [目录进程](catalog-pilot.md) 只在回环地址试读，未接管桌面数据。基线只按发布状态筛选；[旧压测](catalog-capacity.md)只测这条路径，不能外推到新增授权查询或整站。
- [管理员默认策略](../src/main/java/com/dgut/skillmatch/service/RecommendationPolicyStore.java)在无配置行时选 E1，[实际引擎](../src/main/java/com/dgut/skillmatch/recommendation/RecommendationPolicy.java)仍是图谱综合排序，另附技能证据区间。这不代表独立排序实验胜出。策略编号只供管理员与内部审计，不发给师生客户端。

**选一个模块化后端，逐条替换读取和写入。** 沿用 Java 21、JavaFX、JDBC 和 MySQL 8.4。候选为 [Spring Boot MVC](https://docs.spring.io/spring-boot/system-requirements.html)；先验证构建、数据库驱动、鉴权和回退，再锁依赖。当前没有证据需要微服务、独立搜索集群或分布式事务。也不把本机目录直接绑定到公网。

```text
签名桌面端 ── HTTPS /v1 ── 身份与授权 ── 目录 / 私人工作区 / 推荐 / 审计 ── 私网 MySQL
                                   └── 可关闭的建议服务 ── 经评审的外部供应商
```

先抽取接口契约、核心规则、服务端与桌面端。业务模块只通过公开接口交互，每张业务表由一个模块写入。推荐只消费同一时点的授权岗位与本人画像快照，不能自行放宽目录规则。用[模块边界测试](https://docs.spring.io/spring-modulith/reference/verification.html)阻止循环依赖和跨模块访问内部实现。每次只切一个用例，**不双写、不回落到生产库直连**。详见[迁移顺序](market-release-architecture.md)。

## 2. 先验证两项最容易误判的行为

| 验收对象 | 可复现的反例 | 通过条件 |
| --- | --- | --- |
| 岗位能否展示 | 前两条已发布但未授权，第三条有权展示，分页大小 1；随后撤销授权、修改内容或令其过期 | 在 SQL 分页和探测下一页之前核对来源、内容版本、审批、有效期与撤销。第一页只显示第三条；失效后不可见。合法空集为 200，授权依赖不可读为 503，不能读回旧结果。`/healthz` 不查库，`/readyz` 实查依赖。 |
| 推荐有没有漏掉合适岗位 | 只看前 2 名时，两项均与明确偏好冲突，第三名满足方向、明确偏好和全部必需条件 | [原实现](../src/main/java/com/dgut/skillmatch/service/RecommendationService.java)先取 Top N，[页面](../src/main/java/com/dgut/skillmatch/ui/RecommendationPage.java)再分组。新方案先在全部可见候选中核对条件，分组内保持原序，最后限量。先并行离线比较，不改正式结果和历史；未知仍待核，空组不拿冲突项补位。 |

来源链接、可再分发的索引、获准对外展示的在招岗位是三种记录。[甲辰清单](../src/main/resources/intake/NOTICE.txt)须保留署名、许可、改编说明及链接，不能直接作为在招库存。目录之外的详情、对比、提醒、推荐和导出也要逐一验证撤销；一个接口通过不代表其他入口通过。

## 3. 什么时候可以试用？

按两名后端、一名桌面开发、一名独立测试全职协作估算，假定已有可用的身份服务和测试环境。下列工期是工程预算，不是上线承诺。

| 累计时间 | 交付对象 | 仍不能做什么 |
| --- | --- | --- |
| 第 1–2 周 | 研发联调：隔离库、目录授权、登录和撤权，记录可回退的基线。 | 不让外部用户登录，不连接真实招聘库。 |
| 第 3–6 周 | 内部验收：桌面端通过 API 查岗、维护本人画像、对比和查看建议。 | 只用合成数据；未迁移功能保持关闭。 |
| 第 7–10 周 | 候选试点包：签名安装、跨账户授权、压测、备份恢复和回退演练。 | 没有合规审查、岗位授权和负责值班的人，不邀请真实用户。 |
| 第 11 周起 | 前述条件满足后，才考虑小范围邀请。保留已审核规则，不默认切换实验排序。 | 至少观察两周再评审扩量；评审不等于批准公开发布。 |

独立样本招募、岗位授权及资质核定与研发并行，耗时另算。第 2 周依据实测吞吐和未决依赖重估。数据不足时不宣称算法提升；开放雇主直投另行立项。

## 4. 版本放行单

以下均为**待验条件**。每次填写提交与树号、数据库迁移版本、脱敏输入摘要、测试环境、分母、失败与跳过项、回退记录、独立复核人。没有证据就保留未通过状态。

- [ ] **目录与复测。** 在独立、可清空的本机测试库跑下方检查，禁止连接业务库。覆盖空库、旧结构、权限不足、过期边界、并发撤权和恢复。用最小只读账号实测进程；合成数据和正式数据不混库。
- [ ] **身份与桌面。** 使用系统浏览器授权码 + PKCE，不在客户端嵌入密钥（[原生应用](https://www.rfc-editor.org/rfc/rfc8252.html)、[安全实践](https://www.rfc-editor.org/rfc/rfc9700.html)）。服务端按身份、组织、资源和有效授权逐请求校验；停用、撤权后下一请求被拒绝。两名学生、两家组织、教师和管理员交叉验权。分发包不含 JDBC、DAO、数据库配置及演示种子。Windows 中文路径和 100% / 125% / 150% 缩放下实测返回、换号和断网。
- [ ] **推荐与建议。** [预注册](e1-preregistration.md)和[独立评审](decision-contract.md)分开验：至少 200 名授权留出者，其中填报不超过两项技能者至少 50 人，三行业各至少 40 人。相同候选全保留，两名独立评审盲标，分歧由第三人仲裁；按人配对重采样 10,000 次（种子 20261213），nDCG@5 差值的 95% 区间下界大于 0，整体及稀疏组 Recall@5 不下降。仅有分组时不报排名增益。建议另验七日内完成可核查首步的人数占比。缺标、授权缺失或数据泄漏停止评审；全过也只提交人工复核。
- [ ] **数据与第三方。** 责任人逐项核定[个人信息处理](https://www.cac.gov.cn/2021-08/20/c_1631050028355286.htm)、[算法推荐](https://www.cac.gov.cn/2022-01/04/c_1642894606364259.htm)及[网络招聘资质](https://chinajob.mohrss.gov.cn/h5/c/2023-07-03/381610.shtml)适用范围。实测关闭个性化、撤回、导出与删除。外部 AI 默认关；启用前明确接收方、用途、保留期和授权，凭据仅放服务端，不记原文或密钥。[DeepSeek 开放平台政策第七章](https://cdn.deepseek.com/policies/zh-CN/deepseek-open-platform-privacy-policy.html)涉及输入输出的训练用途，不能把去标识等同于保证不训练。拒绝外发、超时或熔断时仍可用本地规则。
- [ ] **迁移与恢复。** 结构迁移与演示种子分离；核对存量结构后显式建基线，用[迁移校验](https://documentation.red-gate.com/flyway/reference/commands/validate)拦截已发布脚本漂移。先扩展再回填核数，旧版退出后再收缩。迁移和运行账号分开，不能以清库脚本升级。[单条原子 DDL](https://dev.mysql.com/doc/refman/8.4/en/atomic-ddl.html)不等于整批事务回滚。隔离环境实测[按时间点恢复](https://dev.mysql.com/doc/refman/8.4/en/point-in-time-recovery.html)，目标 RPO ≤15 分钟、RTO ≤2 小时。
- [ ] **容量与停止条件。** 用 1 万条模拟已授权岗位、50 并发复测，搜索、对比、推荐的 p95 目标分别为 500 ms、1 s、3 s 以内，5xx <0.5%。另做[固定到达率](https://grafana.com/docs/k6/latest/using-k6/scenarios/executors/constant-arrival-rate/)试验，记录实际吞吐、拒绝、超时、丢弃迭代、连接池等待和降载恢复，不只看成功请求。按[发布检查单](release-readiness.md)复核后才考虑限量开放；越权、误发或撤权失效立即停用相关入口，保留脱敏证据并回退至上一个通过验收的服务端版本。

### 可先执行的回归（不是整张放行单）

在隔离副本按[发布检查单](release-readiness.md)配置 JDK 21、MySQL 8.4 和专用测试账号；下列命令从仓库根目录执行。末条适用于已安装 Xvfb 的 Linux，不能替代 Windows 实机测试。

```bash
sh ./mvnw -B -ntp -Dtest=CatalogServerTest,CatalogMySqlIntegrationTest,CatalogCapacityTest,DecisionContractTest test
python3 -m unittest discover -s scripts/blind -p 'test_*.py'
xvfb-run -a bash scripts/check-release.sh
```

对照实际用例报告确认数据库测试真的执行、没有意外跳过，并单独记录桌面端与目录进程走的是哪条路径。上面三条命令不能证明真实岗位授权、独立标注、生产容量或合规性。

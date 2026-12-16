# 短名单会漏掉排在后面的岗位吗？

**会，前提是先截榜、再筛选。** 这次只在合成夹具中比较两个操作的先后，不更改桌面端、推荐服务、默认策略或数据库。

[推荐服务](../src/main/java/com/dgut/skillmatch/service/RecommendationService.java)的图谱路径先为全部候选打分，只对榜首若干岗位生成条件与意向证据。[现有短名单](intent-shortlist.md)在已入榜结果里分组。这里的 A 是证据完整时对这种截断顺序的模拟，不是对页面的端到端测试。页面因证据缺失而不可用，不能算作展示零条。

## 固定什么，改变什么？

[夹具](../src/test/java/com/dgut/skillmatch/eval/SyntheticIntentSlate.java)只接受代码中定义的合成岗位与设置。每个场景的岗位清单就是该场景的全集。没有从旧榜单补全历史、读取真实用户或查询授权目录；也没有用“已发布”或自填授权标志冒充审核。下文的总数仅指夹具条数。

1. 同一画像、同一就绪图谱，调用 `GraphMatchEngine.prepare` 完整打分一次；沿用 `MatchComparator`（总分、置信度、发布时间降序，最后以岗位编号升序打破并列）。用同一画像和岗位同时生成 Q1 和 I1 证据。
2. [对照](../src/test/java/com/dgut/skillmatch/eval/IntentWindowShadow.java)先检查全集、原位次、记录归属、岗位编号正值与唯一性，以及两份证据与岗位的一致性。不同运行即使编号相同也不能拼接。每次比较每行只调用一次现有分类器。
3. A：取前 K 个岗位，再保留同方向且条件有依据的项（FOCUS）。B：保留全集中的 FOCUS，再取前 K 个。都不重新打分、不换序、不用待核项补位。

## 可复现的结果

| 合成用例 | K | A 展示 | B 展示 | 补回 |
| --- | ---: | ---: | ---: | ---: |
| 测试开发：原序为条件冲突、待核、偏好不同、匹配、匹配 | 3 | 0 | 2 | 2 |
| [设计反例](enterprise-foundation.md)：前两项城市不符，第三项匹配 | 2 | 0 | 1 | 1 |
| 前两项已有一项匹配，后面还有两项 | 2 | 1 | 2 | 1 |
| 六项均需核对，没有匹配项 | 3 | 0 | 0 | 0 |

第一行中，学生明确自评了 Java；两份合成岗位的 Java 必需项均达标，未填的 SQL 只是优先项。这两份岗位在原榜排第四、第五，B 保留原来的先后，并未把它们重新评成第一、第二。相反，项目文字提到 Redis 不等于本人给出了必需技能自评；城市、薪资或用工方式缺证据时也不能把未知算作匹配。这里所有办公方式都由夹具明确给出，没有验证数据库默认值的来源。

[测试](../src/test/java/com/dgut/skillmatch/eval/IntentWindowShadowTest.java)还枚举四种分组长度 1 至 6 的全部非空序列，每个序列检查 K 从 1 到长度加 1，共 **36,408** 组。A 是 B 的前缀，B 的展示数等于 K 与全池 FOCUS 数的较小值，四组数量之和等于池大小。这个性质由操作顺序决定，不是推荐精度或用户满意度的提升。

### 复跑与判读

在仓库根目录使用 JDK 21 与 Maven。依赖已缓存时可加 `-o`。以下仅运行不依赖数据库的测试：

```sh
mvn -B -ntp "-Dtest=IntentWindowShadowTest,IntentShortlistTest,RequirementAuditTest,GraphMatchEngineTest,DecisionContractTest,ShortlistNextTest" test
```

在输出中查找 `SYNTHETIC_ONLY`。影子报告固定 `auto_promote=false`，只含范围、状态和汇总，不输出学生、岗位、偏好、原文、哈希或排名明细。只有 `EVALUATED` 包含计数：

- `reviewedVisibleTotal`、`head` 分别是合成全集大小及实际截取数；`originalHeadConflict` 是原前缀的条件冲突数，不是 A 展示的冲突数。
- `baselineShown`、`shadowShown`、`recovered` 是 A、B 的展示数及其差。前缀无匹配而后段有匹配为 `emptyWithRecoverableFocus`；全池无匹配为 `noFocus`。
- 非正 K、缺快照、快照无效或图谱未就绪、未设方向、有效空池分别为 `INVALID_ARGUMENT`、`NO_REVIEWED_SNAPSHOT`、`INVALID_SNAPSHOT`、`NOT_CONFIGURED`、`NO_ELIGIBLE_JOBS`。这些状态不计入可比较样本。

下一步若接入真实数据，仍须验证同一时点的目录授权与撤销、字段来源、本人权限、完整候选成本，并按[放行单](enterprise-foundation.md)独立盲评。本实验不授权接入，也没有测量线上漏推率。

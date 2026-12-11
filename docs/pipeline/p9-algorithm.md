# P9 算法部门交付文档(v2.1 / v3.0)

> 依据:P9 PM 指令(§3 版本体系与算法口径)、`docs/algorithm-design-v3.md`(v3.0 设计)。
> 本文只记录**已实现并已验证**的事实(代码、公式、金标数字、测试结果);未做的写明不做。
> v4(LTR)不在本文范围:引擎级 API 与扩展点见 §8,供下一工程直接续接。

## 1. 版本体系(已实现)

| 项 | 口径 | 位置 |
| --- | --- | --- |
| 可选版本 | `2.0` / `2.1` / `3.0` | `AlgorithmVersion.fromCode`(未知值 IllegalArgumentException 报错列出可选值) |
| 配置默认 | `2.0`(`recommendation.algorithm_version`,AppConfig.load 时校验非法值 → IllegalStateException) | `AppConfig.algorithmVersion()` |
| 单次覆盖 | `generate(Session, long studentId, String algorithmVersion)`(宽容大小写与首尾空格) | `RecommendationService.generate` |
| UI 支持版本列表 | `AlgorithmVersion.supportedVersions()` → `[2.0, 2.1, 3.0]` | UI 直接调,勿硬编码 |
| 落库版本 | `recommendation_runs.algorithm_version` 记**实际生效**版本(回退时 ≠ 请求版本) | `RecommendationService.generate` |
| 审计与解释 | 审计 detail 与 explanation 的 `enhance` 键均记 `effectiveVersion` / `requestedVersion`,回退另记 `fallbackReason` | `auditGenerate` / `MatchExplanation.withEnhance` |

**v2.0 逐位不变**:`MatchEngine.compute` 一字未改,四名演示学生金标(张三 J01 91.3 / 李四 J03 83.2 / 王五 J01 52.0 / 赵六 J04 81.2)与既有测试全部原样通过。

## 2. v2.1(缺口惩罚 + MMR + 反事实,已实现)

公式(全部经测试金标实证):

1. 技能分:`max(0, 45×(0.75×必需覆盖 + 0.25×优先覆盖) − gap_penalty×(1−必需覆盖))`;
   `gap_penalty` 配置 `recommendation.gap_penalty` 默认 5,**≤ 0 时公式退化为 v2.0 完全一致**(`MatchEngine.skillScoreV21`)。
2. 其余四维、置信度、排序与 v2.0 同式(实现只有一份)。
3. MMR 重排:`recommendation.mmr` 默认 true;`argmax[0.7×相关度 − 0.3×max 相似度]`,
   相似度 = 类别/城市/技能三集合 Jaccard;**只重排 Top-N,Top-1 恒不变**(`MmrReranker`)。
4. 反事实解释:差距技能提升到 **level 3**(TARGET_LEVEL=3)整体重算,只保留 `delta > 0`,前 5 条(`CounterfactualAnalyzer`)。
   注意:设计 §5.10.2 的口径是 level 0 → 3、其余 `min(level+1, 5)`;实现统一到 3,与设计有偏差(见 §6 已知限制)。
5. enhance 键:`effectiveVersion=2.1` / `requestedVersion=2.1` / `mmr{applied, rankBeforeMmr}` / `counterfactual[]`。

金标(Top-1 与 v2.0 全部不变):张三 91.0 / 李四 83.2 / 王五 48.9 / 赵六 81.2;置信度 1.000 / 1.000 / 0.443 / 0.925。

## 3. v3.0 数据层(已实现)

| 表 | 作用 | 关键约束 |
| --- | --- | --- |
| `skill_aliases` | 名字归一化入口(如 SpringBoot → Spring Boot) | `UNIQUE KEY (alias)`;`skill_id` FK 级联 |
| `skill_relations` | 先修 PREREQUISITE(有向)/ 相关 RELATED、共现 CO_OCCURS(无向,双向展开) | `UNIQUE KEY (from, to, relation_type)`;权重 CHECK 0..1;禁自环 |

- 建表与种子:`src/main/resources/sql/graph_tables.sql`(幂等:`CREATE TABLE IF NOT EXISTS` + `INSERT IGNORE`,技能 id 一律经 `skills` 字典名字解析);新库由 `db/schema.sql` + 种子全量建,`SchemaInitializer` 对老库幂等补建(检测到表缺失时执行该脚本)。
- 种子规模(实测):先修 33 条 / 相关 30 条 / 共现 32 条(共 95 条关系),就绪下限为节点 ≥ 20、边 ≥ 20、先修 ≥ 5、相关 ≥ 5(`SkillGraph.MIN_*`)。

## 4. v3.0 graph 包(已实现)

| 类 | 职责(一句话) |
| --- | --- |
| `SkillGraph` | 不可变内存图;构建期拒绝自环/未登记 id/负权重/重复边;`ready()`/`fallbackReason()`(GRAPH_NOT_READY / GRAPH_LOAD_ERROR) |
| `GraphLoader` | 从库加载(skills/skill_aliases/skill_relations);**失败不抛**,返回未就绪图 |
| `RelationType` | 三种关系 + 有向/无向语义 |
| `PersonalizedPageRank` | PPR:r(k+1) = (1−d)·p + d·W·r(k);`run()` 内归一化个人化向量(sum=1,全零 → 全零解);`affinity()` = r/max(r) |
| `LearningPathFinder` | 多源 Dijkstra(边代价 1+hours/100)与 4–6 步学习路径;路径证据 ≤ 3 跳(`MAX_EVIDENCE_HOPS`);`MAX_STEPS=6`、`MIN_STEPS=4`、`DEFAULT_HOURS=8` |

## 5. v3.0 引擎与公式(已实现,`recommendation/GraphMatchEngine.java` + `GraphSkillScorer.java`)

**技能分(纯换这一维,其余四维/置信度/排序与 v2.0 同式):**

```
skillScore  = 45×((1−graphWeight)×exactCoverage + graphWeight×graphCoverage)
              − 5×(1−requiredCoverage)          // 下限 0;graphWeight 默认 0.3(0.7×精确 + 0.3×图谱)
graphCoverage = 0.75×(Σ w×affinity / Σ w)_必需 + 0.25×(…)_优先     // 纯亲和度聚合,缺键计 0
exactCoverage = v2.0 同式(精确等级覆盖)
graphConfidence = graphCoverage / max(exactCoverage, 0.01)        // 解释用,可 > 1
```

- 个人化向量 p(s) = 0.6×level/5 + 0.25×项目技术栈使用 + 0.15×实习描述出现;
  β 经 `SkillNormalizer.normalizeSkill` 归一 + 原词回退解析(`SpringBoot` 别名可达),同一技能去重不累加;
  γ 为**技能名小写子串匹配**实习描述(见 §6 已知限制)。
- 亲和度 = PPR 结果 r(s)/max r(s′);`d=0.85`,L1 < 1e-6 或 50 次迭代停。
- 硬约束软扣(总分级,五维和之后一次性减,可叠加):必需核心(weight ≥ 2.5)等级 0 → **−2**(整岗位一次);
  学历要求未达(ANY 不计)→ **−5**;毕业年份区间外(单侧未填不扣)→ **−3**。
- 反事实 / 排序:与 v2.1 共用 `CounterfactualAnalyzer` / `MatchComparator`(v3.0 **不做 MMR**,设计 §5 未引入)。

**服务层接线(`RecommendationService.computeV30Graph` + compute 分发):**

- 就绪检查:`graph.enabled` 关闭 → 回退(原因 GRAPH_DISABLED);`GraphLoader.load` 未就绪 → 回退(原因 = `SkillGraph.fallbackReason()`);引擎异常 → 回退(原因 V30_GRAPH_ERROR)。回退 = 直接 v2.0 引擎,**分数与排序逐位一致**(G-07 集成测试实证),enhance 只记 `effectiveVersion=2.0` / `requestedVersion` / `fallbackReason`。
- 实算:逐岗位 `engine.compute` → `MatchComparator.byScore` 排序 → 每行 enhance 追加
  `graph{coverage, confidence, paths[]}`、`learningPath[{skill, resource, hours}]`、`counterfactual[]`
  (键结构与 `MatchInsights` 一一对应;UI 用 `MatchDetail.insights()` 取类型化对象,**不自己解析 JSON**)。
- 资源/工时:`LearningResourceDao.listAll()` 按技能 `putIfAbsent` 取首条(与 `GraphGoldenTest` 同口径);
  学习路径只读展示,**不落 learning_paths 表**。

## 6. 实测金标(引擎级 `GraphGoldenTest` + 服务级 `RecommendationVersionIntegrationTest` 双重实测)

四名演示学生(Top-1 三版本全部不变:J01 / J03 / J01 / J04):

| 学生 | v2.0 总分 | v2.1 总分 | v3.0 总分 | v3.0 匹配级 | 置信度(三版本同式) |
| --- | --- | --- | --- | --- | --- |
| 张三(student01)→ J01 | 91.3 | 91.0 | **89.1** | HIGH | 1.000 |
| 李四(student02)→ J03 | 83.2 | 83.2 | **78.1** | GOOD | 1.000 |
| 王五(student03)→ J01 | 52.0 | 48.9 | **53.2** | LOW | 0.443 |
| 赵六(student04)→ J04 | 81.2 | 81.2 | **78.9** | GOOD | 0.925 |

张三 J01 拆解(引擎参数 = app.properties 默认 0.3/0.85/50/1e-6):技能分 37.7;
exact 0.8864 / 必需 0.9412 / 图谱 0.7442 / 置信比 0.8395;反事实 Redis 2→3(+1.8)、RabbitMQ 1→3(+1.8)、Linux 2→3(+1.1);
学习路径 4 步 [Redis → RabbitMQ → Linux → Java](末步为优势补步);路径证据 3 条。

其他引擎金标:G-05 空画像技能维 0、置信 0.075、总分非负;G-06 缺省意向维度 10(同 v2.0 缺省口径);
G-08/G-09 边界在 `GraphSkillScorerTest`(缺口惩罚低于 v2.0、相关技能部分图谱学分)。

## 7. 设计文档带宽偏差(重要发现,非实现缺陷)

`docs/algorithm-design-v3.md` 金标表写 G-01 张三 ≥90、G-02 李四 ≥80、G-04 赵六 ≥80,
**按该文档自己的公式跑不出来**:实测 89.1 / 78.1 / 78.9。原因(手推复核过):

1. 亲和度 = r/max(r) 归一化使**已掌握技能的亲和度也 < 1**(只有秩第一的技能为 1)
   → 强画像的图谱覆盖 < 精确覆盖(张三 0.7442 < 0.8864),0.3 权重的图谱项拖低混合分;
2. v3.0 固定缺口惩罚 5×(1−必需覆盖)(张三必需覆盖 0.9412 → 再扣 ~0.29)。

实现与设计公式逐条一致(已对照 §5.2.1–§5.4 核验,`GraphSkillScorerTest` 金标数值手推实证);
弱画像(王五)反而因相关技能亲和度拿到部分图谱学分(+1.2)。**处置:不擅改公式,金标按实测值锁定**,
带宽偏差记入本文档与测试消息(测试断言即注释了偏差口径)。若老师要求达标带,需改亲和度口径
(如已掌握技能 affinity 恒 1)或降 gap 惩罚系数 —— 这是设计决策,留给 PM/评审拍板。

## 8. v4 工程师须知(引擎级 API 与扩展点)

**离线批算入口(EV-03/EV-04,2.0/2.1/3.0 全部可批算):**

- 服务级:`generate(Session, studentId, version)` 逐学生逐版本(写库,含审计)。
- 引擎级(不写库,推荐评估用):`GraphGoldenTest` 就是完整范例 —— 装配口径镜像服务层
  (`loadProfile` / `publishedJobs` = `JobDao.listAllForAdmin()` 过滤 PUBLISHED / `requirementsOf`),
  然后:

```java
GraphMatchEngine engine = new GraphMatchEngine(graph, 0.85, 50, 1e-6, 0.3,
        resourceBySkill, hoursBySkill);            // 参数与 app.properties 默认一致
MatchResult r     = engine.compute(0, studentId, profile, requirement); // 完整结果(五维+置信+解释)
SkillBreakdown b  = engine.breakdown(profile, requirement);             // 技能分拆解(enhance.graph 数据源)
double total      = engine.totalScoreOf(profile, requirement);          // 总分(反事实注入点)
List<Map<String,Object>> paths = engine.graphPaths(profile, requirement);   // 路径证据
List<Step> steps  = engine.learningPath(profile, requirement);             // 4–6 步学习路径
```

v2.1 同理:`MatchEngine.computeV21(0, studentId, p, r, gapPenalty)`;v2.0:`MatchEngine.compute(…)`。

**扩展点(接 LTR 时要动的文件):**

1. `AlgorithmVersion`:加 V4_0(`code()`/`fromCode()`/`supportedVersions()` 自动带上)。
2. `AppConfig.validateAlgorithmVersion` 与 `app.properties`:新增 `recommendation.algorithm_version` 合法值。
3. `RecommendationService.compute` 分发:加 V4_0 分支(建议同样「增强失败回退 v2.0」结构,口径与 2.1/3.0 一致)。
4. `MatchInsights`:enhance 键解析若新增字段,同步加 record 组件与解析(UI 不解析 JSON)。
5. `MatchResultDao` / `match_results`:全版本共用一套行结构(rank_no 口径见 `withRunAndRank`),LTR 不需要新列的话零改动。

**已知限制(诚实记录):**

1. 反事实 TARGET_LEVEL=3 与设计 §5.10.2(level 0 → 3,其余 min(level+1,5))不一致;level 1 的技能按设计应提到 2,实现提到 3。2.1/3.0 共用此实现,改动在 `CounterfactualAnalyzer.TARGET_LEVEL`。
2. γ(实习描述)用技能名小写子串匹配,短名技能(C / Go / R 等)在长描述里可能误配(子串命中即记使用);α/β 不受影响。
3. v3.0 无 MMR(设计未引入);v2.1 的 MMR 才做多样性重排。
4. 图谱就绪是**加载期全局判断**(边数下限),不做按学生/岗位的局部降级;未就绪整体回退 v2.0(G-07 逐位一致)。
5. `GraphMatchEngine` 每行 enhance 阶段会重算一次 PPR(breakdown/graphPaths/learningPath 共用同口径,确定性保证逐位一致),Top-N=20 时 CPU 可忽略;若未来 top_n 调大,可考虑按 run 缓存亲和度。

## 9. 测试清单(全部实测通过)

| 测试类 | 用例数 | 覆盖 |
| --- | --- | --- |
| `GapPenaltyTest` / `MmrRerankerTest` / `CounterfactualAnalyzerTest` | 5 + 7 + 5 | v2.1 公式金标(缺口惩罚退化口径、MMR Top-1 不变、反事实正增益) |
| `graph/SkillGraphTest`、`GraphLoaderIntegrationTest`、`PersonalizedPageRankTest`、`LearningPathFinderTest` | 5+3+9+9 | 图数据结构、加载失败不抛、PPR 收敛/孤立点、Dijkstra 与路径边界 |
| `GraphSkillScorerTest` | 6 | 技能分公式金标(手推 23.1/21.75/42 等)、空画像下限 0、gw=0、缺键计 0 |
| `GraphMatchEngineTest` | 13 | 引擎全链路金标(77.1 全维拆解、硬约束差分、反事实、路径、确定性) |
| `GraphGoldenTest` | 8 | 测试库数据金标 G-01..G-11(见 §6 数字) |
| `RecommendationVersionIntegrationTest` | 8 | §3.4 服务层集成(见 §10) |

## 10. 服务层集成验证事实(§3.4 全项通过)

`RecommendationVersionIntegrationTest`(测试库 `skillmatch_test_alg`,MySQL 127.0.0.1:3307):

1. 三版本各生成一次:2.0/2.1/**3.0 实算**分别落 `2.0`/`2.1`/`3.0`;张三 Top-1 均 J01。
2. `rank_no` = 1..N 最终展示序(MMR 重排后),`GROUP_CONCAT` 逐位断言,无 NULL 行。
3. explanation 经 `MatchDetail.insights()` 解析为 `MatchInsights`(永不为 null):
   v3.0 行有 graphCoverage/graphConfidence/graphPaths/learningPath/counterfactual 全套字段。
4. 单次覆盖不影响配置默认:覆盖 2.1 后,默认生成仍落 2.0(`app.properties` 默认未动)。
5. 未知版本(含 `4.0`/`v2`/空串)→ IllegalArgumentException 列出可选值;`" 2.1 "` 宽容入参。
6. 管理员代生成审计:detail 记实际版本(3.0 实算记 3.0,不记 fallbackReason)。
7. **G-07 回退**:清空 `skill_relations` → 生成 3.0 → 回退 2.0,**总分/置信度/岗位序与纯 2.0 逐位一致**,
   审计记 `requestedVersion=3.0` + `fallbackReason=GRAPH_NOT_READY`;finally 按快照回填关系行,
   收尾断言图谱重新就绪。
8. 公平性红线:同画像不同姓名/学号 → 排序与分数逐位一致(姓名/学号不进排序键)。
9. 空画像 BIZ-007 保护与版本无关(三版本一致)。

## 11. 运行口径(本文所有数字的复现命令)

```bash
export JAVA_HOME='C:\Users\30828\Desktop\测试\java-final-handoff\tools\jdk-21'
export SKILLMATCH_TEST_DB=skillmatch_test_alg
cd …/.worktrees/alg
../../tools/maven/bin/mvn -B test                                   # 全量(数字见交付报告)
../../tools/maven/bin/mvn -B test -Dtest=GraphGoldenTest -Dsurefire.failIfNoSpecifiedTests=false
../../tools/maven/bin/mvn -B test -Dtest=RecommendationVersionIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false
```

金标打印在测试 stdout(`P9 金标实测:` / `[G-0x]`),在 `target/surefire-reports/TEST-*.xml` 里可 grep。
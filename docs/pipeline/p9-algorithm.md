# P9 算法部门交付文档(v2.1 / v3.0 / v4.0)

> 依据:P9 PM 指令(§3 版本体系与算法口径)、`docs/algorithm-design-v3.md`、
> `docs/algorithm-design-v4.md`(v4.0 设计)。
> 本文只记录**已实现并已验证**的事实(代码、公式、金标数字、测试结果);未做的写明不做。
> v4 的训练与评估数据为**合成数据**(课程级模拟),非真实招聘数据;默认版本由
> `docs/pipeline/p9-requirements.md` §5 预注册闸门决定,实测报告见 `eval-report-v4.md`。

## 1. 版本体系(已实现)

| 项 | 口径 | 位置 |
| --- | --- | --- |
| 可选版本 | `2.0` / `2.1` / `3.0` / `4.0` | `AlgorithmVersion.fromCode`(未知值 IllegalArgumentException 报错列出可选值) |
| 配置默认 | `3.0`(`recommendation.algorithm_version`,AppConfig.load 时校验非法值 → IllegalStateException;v4 未过 G1、v3 通过自身验收,按预注册闸门取 3.0) | `AppConfig.algorithmVersion()` |
| 单次覆盖 | `generate(Session, long studentId, String algorithmVersion)`(宽容大小写与首尾空格) | `RecommendationService.generate` |
| UI 支持版本列表 | `AlgorithmVersion.supportedVersions()` → `[2.0, 2.1, 3.0, 4.0]` | UI 直接调,勿硬编码 |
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

## 8. v4.0 实现(多路召回 + 35 维特征 + Pairwise LTR + 校准 + 重排 + 归因 + 降级链)

**代码落点:**

| 环节 | 类 | 说明 |
| --- | --- | --- |
| 多路召回 | `ltr/CandidateGenerator` | 技能 30 / 类别 20 / 图谱 20 / 文本 20 / 热度 10 / 新鲜度 10,并集去重后截断 100;不足 10 个按规则分回填 |
| 特征 | `ltr/FeatureSchema`、`FeatureVector`、`FeatureExtractor` | 35 维、顺序固定、全部归一化到 [0,1];复用 `MatchEngine.components` 与图谱/文本/时效信号 |
| 排序学习 | `ltr/PairwiseLogisticRegression` | SGD,lr=0.01、L2=0.001、100 epoch、patience=5,固定随机种子 |
| 校准 | `ltr/PlattCalibration` | 验证集拟合 A/B,A 钳制 >0 以保持排序单调 |
| 模型 | `ltr/LtrModel` | 记录 35 维权重 + A/B;`fromJson` 严格校验特征名逐位一致、权重有限、A>0 |
| 训练/评估 | `ltr/SyntheticDataGenerator`、`ModelEvaluator`、`ModelTrainer` | 200 学生 × 50 岗位、按学生 80/10/10 划分;**合成数据,非真实招聘数据** |
| 引擎 | `recommendation/LtrMatchEngine` | v2 五维分仅作展示参考,总分 = round1(100 × 校准概率);解释含 `ltrSummary` 与 `featureAttribution` |
| 服务分发 | `RecommendationService.computeV40OrFallback` | 4.0 请求 → 召回 → 打分 → MMR → 归因;失败按 v3 → v2 降级 |

**模型加载顺序:** `recommendation.ltr_model`(配置)→ 系统属性 `skillmatch.ltr.model`
→ classpath `/model/ltr-model.json`;任一环节缺失/损坏返回 null,由服务层回退。
降级原因:`LTR_DISABLED`(开关关闭)、`LTR_MODEL_MISSING`(模型缺失/损坏)、
`V40_INFERENCE_ERROR`(推理异常);`recommendation_runs.algorithm_version` 记实际生效版本。

**训练与闸门实测(2026-12-11,`V4GateEvaluationTest`):**

- 训练/验证/测试对 9600 / 1200 / 1200;测试集 pairwise 0.8550、AUC 0.9581、ECE 0.0984。
- G1(EV-02 30 组标注)v4 nDCG@5 0.9852 < v2 1.0000 → **FAIL**(P@3/MRR 持平)。
- G2(四演示生 Top-1)v2/v4 均 `[J01, J03, J01, J04]` → **PASS**。
- G3(pairwise ≥0.75 且 AUC ≥0.80)→ **PASS**。
- 按预注册规则检查 v3 自身验收:EV-02 三项与 v2 持平、Top-1 不变、种子库不触发回退 → **PASS**
  → 默认版本取 `3.0`;v4.0 保持可切换。完整报告:`docs/pipeline/eval-report-v4.md`。

**已知限制(诚实记录):**

1. 热度通道已实现,但服务层当前传入空流行度映射(未接行为计数),该通道实际不贡献候选。
2. v4 的五维分/等级拆解仍复用 v2 规则口径(仅展示参考);排序总分来自校准概率,二者不构成同一评分体系。
3. 合成数据是特征级课程模拟,结论只说明链路与相对趋势,不外推真实招聘效果。
4. 反事实 TARGET_LEVEL=3 与设计 §5.10.2(level 0 → 3,其余 min(level+1,5))不一致;level 1 的技能按设计应提到 2,实现提到 3。改动在 `CounterfactualAnalyzer.TARGET_LEVEL`。
5. γ(实习描述)用技能名小写子串匹配,短名技能(C / Go / R 等)在长描述里可能误配(子串命中即记使用);α/β 不受影响。
6. v3.0 无 MMR(设计未引入);v2.1 与 v4.0 的 MMR 才做多样性重排。
7. 图谱就绪是**加载期全局判断**(边数下限),不做按学生/岗位的局部降级;未就绪整体回退 v2.0(G-07 逐位一致)。

**引擎级批算入口(不写库):** `GraphGoldenTest` 是完整范例 —— 装配口径镜像服务层
(`loadProfile` / `publishedJobs` = `JobDao.listAllForAdmin()` 过滤 PUBLISHED / `requirementsOf`),
然后按版本调用 `MatchEngine.compute`、`MatchEngine.computeV21`、`GraphMatchEngine.compute`
或 `new LtrMatchEngine(model, extractor).compute(...)`。

## 9. 测试清单(全部实测通过)

| 测试类 | 用例数 | 覆盖 |
| --- | --- | --- |
| `GapPenaltyTest` / `MmrRerankerTest` / `CounterfactualAnalyzerTest` | 5 + 7 + 5 | v2.1 公式金标(缺口惩罚退化口径、MMR Top-1 不变、反事实正增益) |
| `graph/SkillGraphTest`、`GraphLoaderIntegrationTest`、`PersonalizedPageRankTest`、`LearningPathFinderTest` | 5+3+9+9 | 图数据结构、加载失败不抛、PPR 收敛/孤立点、Dijkstra 与路径边界 |
| `GraphSkillScorerTest` | 6 | 技能分公式金标(手推 23.1/21.75/42 等)、空画像下限 0、gw=0、缺键计 0 |
| `GraphMatchEngineTest` | 13 | 引擎全链路金标(77.1 全维拆解、硬约束差分、反事实、路径、确定性) |
| `GraphGoldenTest` | 8 | 测试库数据金标 G-01..G-11(见 §6 数字) |
| `RecommendationVersionIntegrationTest` | 8 | §3.4 服务层集成(见 §10) |
| `LtrCoreTest` | 4 | 35 维 schema、特征向量维度/非有限值防御、入库模型加载与校验、校准单调 |
| `V4GateEvaluationTest` | 1 | v4 闸门 G1/G2/G3、v3 自身验收、模型缺失回退(v3/v2) |

## 10. 服务层集成验证事实(§3.4 全项通过)

`RecommendationVersionIntegrationTest`(测试库 `skillmatch_test_alg`,MySQL 127.0.0.1:3307):

1. 三版本各生成一次:2.0/2.1/**3.0 实算**分别落 `2.0`/`2.1`/`3.0`;张三 Top-1 均 J01。
2. `rank_no` = 1..N 最终展示序(MMR 重排后),`GROUP_CONCAT` 逐位断言,无 NULL 行。
3. explanation 经 `MatchDetail.insights()` 解析为 `MatchInsights`(永不为 null):
   v3.0 行有 graphCoverage/graphConfidence/graphPaths/learningPath/counterfactual 全套字段。
4. 单次覆盖不影响配置默认:覆盖 2.1 后,默认生成落配置默认 `3.0`(预注册闸门结论)。
5. 未知版本(含 `9.9`/`v2`/空串)→ IllegalArgumentException 列出可选值;`" 2.1 "` 宽容入参。
6. 管理员代生成审计:detail 记实际版本(3.0 实算记 3.0,不记 fallbackReason)。
7. **G-07 回退**:清空 `skill_relations` → 生成 3.0 → 回退 2.0,**总分/置信度/岗位序与纯 2.0 逐位一致**,
   审计记 `requestedVersion=3.0` + `fallbackReason=GRAPH_NOT_READY`;finally 按快照回填关系行,
   收尾断言图谱重新就绪。
8. 公平性红线:同画像不同姓名/学号 → 排序与分数逐位一致(姓名/学号不进排序键)。
9. 空画像 BIZ-007 保护与版本无关(四版本一致)。

## 11. 运行口径(本文所有数字的复现命令)

```bash
export JAVA_HOME='C:\Users\30828\Desktop\测试\java-final-handoff\tools\jdk-21'
export SKILLMATCH_TEST_DB=skillmatch_test_alg
cd …/.worktrees/alg
../../tools/maven/bin/mvn -B test                                   # 全量(数字见交付报告)
../../tools/maven/bin/mvn -B test -Dtest=GraphGoldenTest -Dsurefire.failIfNoSpecifiedTests=false
../../tools/maven/bin/mvn -B test -Dtest=RecommendationVersionIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false
../../tools/maven/bin/mvn -B test -Dtest=V4GateEvaluationTest,LtrCoreTest -Dsurefire.failIfNoSpecifiedTests=false
# 重新训练模型(产物写 src/main/resources/model/ltr-model.json,需先编译 target/classes)
java -cp target/classes com.dgut.skillmatch.ltr.ModelTrainer
```

金标打印在测试 stdout(`P9 金标实测:` / `[G-0x]`),在 `target/surefire-reports/TEST-*.xml` 里可 grep。
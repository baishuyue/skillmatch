# SkillMatch 推荐算法设计（v2.0，Windows 实现版）

| 项目 | 内容 |
| --- | --- |
| 文档定位 | **算法专用技术方案**，不依赖运行环境；Windows 上用纯 Java + JUnit 即可实现和验证 |
| 适用代码 | `com.dgut.skillmatch.recommendation` 包 |
| 当前实现 | v1.0（commit `afbd6e4`，`MatchEngine` 95.9% 行覆盖） |
| 目标版本 | v2.0：修正置信度、项目质量、边界处理，补评估与黄金用例 |
| 与主设计关系 | 与 `technical-design.md` v1.4 附录 A 冲突时，**以本文为准**；实现后同步回写主设计 |
| 权重变化 | **不改五维权重**，保证 v1.0 / v2.0 可对比；只修正规则与边界 |

---

## 0. 一句话结论

当前 v1.0 算法主体是对的：五维加权、技能覆盖率、优势/差距、解释都能跑通，测试也覆盖得不错。  
v2.0 不需要推翻重写，只需要做 **“修正 + 加固 + 可评估”**：

1. 修正置信度的“经历完整度”（项目或实习至少一类）；
2. 收紧项目质量分，避免不完整项目白拿 1 分；
3. 明确空画像、无技能、无偏好、无岗位等边界；
4. 补一套 30 组标注评估和黄金用例；
5. 把算法版本升到 `2.0`，保留 v1.0 历史结果。

---

## 1. 目标与非目标

### 1.1 目标

| 目标 | 说明 |
| --- | --- |
| 可解释 | 每个分数都能拆到技能、偏好、背景、经历、潜力 |
| 可复现 | 同一画像 + 同一岗位 + 同一算法版本 → 完全相同结果 |
| 可测试 | 纯 Java，无 JavaFX、无数据库依赖；JUnit 可覆盖 |
| 可演示 | 4 名演示学生能稳定跑出高/中/低匹配差异 |
| 可扩展 | 后续可加真实岗位数据、更多技能、权重调整，不破坏历史 |
| 公平 | 不使用性别、年龄、民族、籍贯、院校背景等敏感特征 |

### 1.2 非目标

- 不做协同过滤（没有真实投递行为数据，冷启动严重）；
- 不让大模型直接打分或排名；
- 不承诺真实招聘成功率；
- 不做简历 OCR、人脸识别、声纹识别；
- 不在本阶段引入机器学习模型训练。

---

## 2. v1.0 现状与问题

### 2.1 已实现且正确的部分

```text
总分 = 技能匹配 45
     + 求职意向 20
     + 专业背景 15
     + 项目实习 10
     + 成长潜力 10
```

- 技能分：`coverage = min(学生等级 / 岗位最低等级, 1.0)`；
- 必需技能 75%、加分技能 25%；
- 权重 1.0–3.0；
- 排序：总分 ↓、置信度 ↓、发布时间 ↓、岗位 id ↑；
- 匹配等级：≥85 高、70–84.9 较高、55–69.9 中等、<55 待提升；
- 优势/差距各取加权前三；
- 解释 JSON 含 summary、skill、preference、background、experience、potential、confidence；
- 222 个测试全绿，`MatchEngine` 95.9% 行覆盖。

### 2.2 必须修的缺陷

| 编号 | 问题 | 位置 | 影响 |
| --- | --- | --- | --- |
| A-01 | 置信度的“经历完整度”只看实习，不看项目 | `MatchEngine.experienceCompleteness` | 有项目无实习的学生置信度被扣 0.2 |
| A-02 | 项目质量分对“不完整项目”也给 1 分 | `MatchEngine.qualityScore` | 不完整项目白拿分，和设计口径不一致 |
| A-03 | 空画像仍可生成推荐 | `RecommendationService.generate` | 与设计“提示先完善画像”不一致 |
| A-04 | 算法评估样本太少 | `Ev01EvaluationTest` | 4 学生 × 10 岗位，每人 1 个相关岗位，P@3/P@5 被锁死 |
| A-05 | 技术栈匹配只做精确字符串匹配 | `MatchEngine.isRelatedProject` | `Spring Boot` vs `SpringBoot` 不匹配 |
| A-06 | 分数显示去掉末尾 0 | `MatchLevel.formatScore` | 91.0 显示 91，报告口径不统一 |
| A-07 | 算法版本仍是 1.0 | `app.properties` | 修规则后不升版本，历史结果无法区分 |

### 2.3 v1.0 实测分数（测试库）

| 学生 | 岗位 | 技能 | 意向 | 背景 | 经历 | 潜力 | 总分 | 置信度 |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 张三 | J01 Java 后端 | 39.9 | 19.0 | 15.0 | 10.0 | 7.4 | **91.3** | 1.000 |
| 李四 | J03 前端 | 37.5 | 19.0 | 15.0 | 6.0 | 5.7 | **83.2** | 0.800 |
| 王五 | J01 Java 后端 | 17.0 | 18.0 | 15.0 | 0.0 | 2.0 | **52.0** | 0.443 |
| 赵六 | J04 数据分析 | 37.5 | 20.0 | 15.0 | 3.5 | 5.2 | **81.2** | 0.725 |

这组数字可以直接作为 v2.0 的黄金用例基准；v2.0 修置信度后，李四/赵六的置信度应变成 1.000/0.925，总分不变。

---

## 3. 输入 / 输出模型

### 3.1 学生画像

```java
public record StudentProfile(
    Student student,
    Major major,
    List<StudentSkill> skills,
    List<Project> projects,
    List<Experience> experiences,
    List<Certificate> certificates,
    CareerPreference preference
) {
    public int levelOf(long skillId) { ... }
    public Optional<StudentSkill> skillOf(long skillId) { ... }
}
```

约束：

- `skills`、`projects`、`experiences`、`certificates` 使用 `List.copyOf()`；
- `major` 允许为 null；
- `preference` 允许为 null；
- 技能等级 1–5，缺失为 0。

### 3.2 岗位要求

```java
public record JobRequirement(
    Job job,
    String categoryName,
    List<JobSkill> skills,
    List<JobMajor> majors
) {
    public List<JobSkill> requiredSkills() { ... }
    public List<JobSkill> preferredSkills() { ... }
}
```

约束：

- 已发布岗位至少 1 个 REQUIRED 技能；
- 技能权重 1.0–3.0；
- 同一技能不能同时出现在 REQUIRED 和 PREFERRED；
- 岗位必须有 category；`categoryName` 可为空字符串，但匹配经历时会退化。

### 3.3 单岗位结果

```java
public record MatchResult(
    long runId,
    long studentId,
    long jobId,
    BigDecimal totalScore,
    BigDecimal skillScore,
    BigDecimal preferenceScore,
    BigDecimal backgroundScore,
    BigDecimal experienceScore,
    BigDecimal potentialScore,
    BigDecimal confidence,
    MatchLevel matchLevel,
    String strengthsJson,
    String gapsJson,
    String explanationJson
) {}
```

### 3.4 解释结构

`explanationJson` 建议固定为：

```json
{
  "summary": "总分 91.3(高匹配):技能 39.9/45、求职意向 19.0/20、背景 15.0/15、经历 10.0/10、潜力 7.4/10",
  "skill": "必需技能覆盖率 88.6%,优先技能覆盖率 100.0%。优势:Java、MySQL、Spring Boot;差距:Redis。",
  "preference": "期望类别一致,期望城市一致(东莞),薪资范围重叠,用工类型匹配,办公方式一致。",
  "background": "专业符合岗位必需要求,学历达标,毕业年份在岗位要求范围内,所学专业:计算机科学与技术。",
  "experience": "2 段相关项目/2 段项目,1 段相关实习:星图科技 Java 后端开发实习生,完整项目 2 段。",
  "potential": "技能广度 7 项,平均掌握等级 2.7,证书 2 张。",
  "confidence": "画像完整度 1.000"
}
```

`strengthsJson` / `gapsJson` 条目：

```json
{
  "skill": "Java",
  "level": 4,
  "requiredLevel": 3,
  "weight": 3.0,
  "coverage": "100.0%",
  "gap": 0
}
```

---

## 4. v2.0 精确规则

> 权重不变：45 + 20 + 15 + 10 + 10 = 100。

### 4.1 技能匹配（45 分）

对岗位每条技能要求：

```text
coverage = 0                                  学生没有该技能
coverage = min(学生等级 / 岗位最低等级, 1.0)     学生有该技能
```

```text
requiredCoverage = Σ(weight_i × coverage_i) / Σ(weight_i)
preferredCoverage = Σ(weight_j × coverage_j) / Σ(weight_j)

skillScore = 45 × (0.75 × requiredCoverage + 0.25 × preferredCoverage)
```

边界：

| 情况 | 处理 |
| --- | --- |
| 没有加分技能 | `preferredCoverage = requiredCoverage` |
| 没有必需技能 | 岗位发布校验拒绝；算法层按 0 处理并记录告警 |
| 权重和为 0 | 技能分 0，记录审计日志 |
| 学生没有任何技能 | 技能分 0 |
| 学生等级 > 5 | 输入校验拒绝 |
| 同一技能重复 | 发布岗位时拒绝；算法层按一条处理 |

**v2.0 新增：技能名归一化（可选但推荐）**

```text
normalize(name) = lowercase(trim(name))
remove spaces / hyphens / underscores
alias: "springboot" -> "spring boot"
       "vuejs" -> "vue"
       "nodejs" -> "node.js"
```

只用于“项目技术栈 ↔ 岗位技能”相关性判断，不改变技能 ID 和分数。

### 4.2 求职意向（20 分）

| 子项 | 分值 | 规则 |
| --- | ---: | --- |
| 岗位类别 | 6 | 首选类别一致 6；未填写 3；不一致 0 |
| 城市 | 6 | 偏好城市一致 6；未填写 3；不一致 0 |
| 薪资 | 4 | 区间重叠 4；部分重叠 2；不重叠 0；任一侧未填 2 |
| 用工类型 | 2 | 岗位“两者皆可”2；学生“两者皆可”1；一致 2；否则 0 |
| 办公方式 | 2 | 一致 2；学生无偏好 1；岗位混合办公 1；否则 0 |

薪资部分重叠：

```text
gap = |不重叠的差额|
threshold = 0.2 × max(岗位上限, 学生上限)
gap <= threshold -> 2 分
```

城市比较：忽略首尾空格，不区分大小写。

### 4.3 专业背景（15 分）

| 子项 | 分值 | 规则 |
| --- | ---: | --- |
| 专业 | 7 | 命中必需 7；命中优先 5.5；岗位无任何专业要求 3.5；同专业大类 4；其余 0 |
| 学历 | 5 | 满足 5；岗位不限 2.5；不满足 0 |
| 毕业年份 | 3 | 在区间内 3；岗位不限/学生未填 1.5；区间外 0 |

说明：

- 学生未填专业：岗位无要求时 3.5，否则 0；
- 岗位只设置“优先专业”没有“必需专业”时，命中优先得 5.5，同大类 4，其余 0；
- 不要把“院校背景”纳入评分。

### 4.4 项目实习（10 分）

#### 相关项目（4 分）

```text
相关项目数 = 0 -> 0
相关项目数 = 1 -> 2
相关项目数 >= 2 -> 4
```

相关性判断（满足任一）：

1. 项目技术栈包含岗位技能名（归一化后）；
2. 项目名称包含岗位类别关键词；
3. 项目描述包含岗位必需技能名。

#### 相关实习（4 分）

```text
有相关实习 -> 4
没有相关实习，但有任意实习 -> 2
没有实习 -> 0
```

相关性判断（满足任一）：

1. 实习岗位名称包含岗位类别关键词；
2. 实习描述包含岗位必需技能名；
3. 实习岗位名称与目标岗位标题关键词重合。

#### 项目质量（2 分）

**v2.0 修正：**

| 条件 | 分值 |
| --- | ---: |
| 完整项目 ≥ 2 个 | 2 |
| 完整项目 = 1 个 | 1.5 |
| 没有完整项目，但有部分信息项目 | 1 |
| 没有项目 | 0 |

“完整项目” = 角色、技术栈、描述三项都非空。

> v1.0 对“有项目但都不完整”也给 1 分，和设计一致；但 v1.0 对“有 1 个完整项目 + 1 个不完整项目”只给 1.5，这是正确的。真正需要修的是：**不要把“只有不完整项目”和“完整项目”混在一起算 1 分**；实现时按上表写清楚即可。

### 4.5 成长潜力（10 分）

| 子项 | 分值 | 规则 |
| --- | ---: | --- |
| 技能广度 | 3 | `min(技能数, 10) / 10 × 3` |
| 技能等级 | 3 | `(平均等级 - 1) / 4 × 3`；无技能 0 |
| 证书 | 2 | 0 张 0；1 张 1；≥2 张 2 |
| 经历多样性 | 2 | 项目+实习 2；只有一类 1；都没有 0 |

### 4.6 置信度（0–1）

```text
confidence =
    0.35 × 技能完整度
  + 0.25 × 项目完整度
  + 0.20 × 偏好完整度
  + 0.20 × 经历完整度
```

**v2.0 关键修正：**

```text
经历完整度 =
    1.0    如果 项目数 + 实习数 >= 1
    0.0    如果 项目数 + 实习数 = 0
```

不再只看实习。

技能完整度：

```text
skillCompleteness =
    0.6 × min(技能数, 5) / 5
  + 0.4 × 有证据说明的技能数 / max(技能数, 1)
```

项目完整度：

| 项目数 | 分值 |
| --- | ---: |
| 0 | 0.3 |
| 1 | 0.7 |
| ≥2 | 1.0 |

偏好完整度：5 个字段各 0.2：

1. 首选岗位类别；
2. 偏好城市；
3. 薪资上下限（都填才算）；
4. 用工类型（默认 BOTH 视为已填）；
5. 远程偏好（默认 ANY 视为已填）。

没有偏好记录 → 0。

**示例：**

学生有 5 个技能，其中 3 个有证据；2 个项目；偏好 5 项全填；有 1 段实习：

```text
skillCompleteness = 0.6 × 1.0 + 0.4 × 0.6 = 0.84
projectCompleteness = 1.0
preferenceCompleteness = 1.0
experienceCompleteness = 1.0

confidence = 0.35×0.84 + 0.25×1.0 + 0.20×1.0 + 0.20×1.0
          = 0.294 + 0.25 + 0.20 + 0.20
          = 0.744
```

**李四（有 2 个项目、无实习）v2.0：**

```text
experienceCompleteness = 1.0
confidence = 1.000
```

**赵六（有 1 个项目、无实习）v2.0：**

```text
experienceCompleteness = 1.0
confidence = 0.925
```

### 4.7 总分、排序、等级

```text
totalScore = skillScore + preferenceScore + backgroundScore
           + experienceScore + potentialScore
```

- 各分项四舍五入到 0.1；
- 总分再四舍五入到 0.1；
- 范围 0–100；
- 排序：
  1. `totalScore` 降序；
  2. `confidence` 降序；
  3. `publishedAt` 降序；
  4. `jobId` 升序。

匹配等级：

| 总分 | 等级 | 代码 |
| --- | --- | --- |
| 85–100 | 高匹配 | HIGH |
| 70–84.9 | 较高匹配 | GOOD |
| 55–69.9 | 中等匹配 | MEDIUM |
| 0–54.9 | 待提升 | LOW |

### 4.8 优势、差距、解释

对岗位每条技能要求：

```text
coverage = min(学生等级 / 岗位最低等级, 1.0)
```

- `coverage >= 0.8` 且学生等级 ≥ 最低等级 → 优势候选；
- `coverage < 0.8` → 差距候选；
- 学生没有该技能 → 差距候选。

优势：按 `weight × coverage` 降序，最多 3 条。  
差距：按 `weight × (1 - coverage)` 降序，最多 3 条。

解释必须由真实计算值生成，不允许固定话术：

```text
你的{strengthSkills}等级较高，覆盖了目标岗位的核心要求；
主要差距是{gapSkills}，建议优先补齐。
```

有相关项目/实习时追加：

```text
你有{experience}经历，与目标岗位相关度较高。
```

### 4.9 边界与异常

| 情况 | v2.0 处理 |
| --- | --- |
| 学生没有技能 | 技能分 0；置信度低；仍可生成推荐，但 UI 提示先补技能 |
| 学生没有偏好 | 相关子项给中性分 |
| 没有 PUBLISHED 岗位 | 返回空推荐，提示管理员先发布岗位 |
| 岗位缺少必需技能 | 发布时拒绝；算法层按 0 处理并告警 |
| 岗位权重和为 0 | 技能分 0，记录审计日志 |
| 学生画像为空（无技能、无项目、无实习、无偏好） | 抛 `BIZ-007`“请先完善画像”，不生成推荐 |
| 数据库写入失败 | 回滚，提示“推荐生成失败，请稍后重试” |
| 计算过程中空指针 | 捕获并记录，返回错误，不写半截数据 |
| 岗位已归档 | 不进入候选；历史推荐结果保留快照 |
| 技能已停用 | 不进入学生可添加列表；历史数据保留 |

### 4.10 算法版本与快照

- `ALGORITHM_VERSION = "2.0"`；
- `recommendation_runs.algorithm_version` 记录版本；
- `profile_hash` 使用 SHA-256，对画像规范化字符串求哈希；
- 修改权重或规则必须升版本，不能覆盖历史结果；
- v1.0 历史结果保留，报告可对比 v1.0 vs v2.0。

---

## 5. 评估设计

### 5.1 评估样本

构造 **30 组标注样本**：

- 5 名学生 × 6 个岗位；
- 每名学生 6 个岗位中：2 个相关、2 个部分相关、2 个不相关；
- 学生画像覆盖：高匹配、中等匹配、低匹配、偏前端、偏数据分析；
- 岗位覆盖：后端、前端、数据分析、算法、测试、运维、产品、运营、嵌入式。

### 5.2 标注规则

| 标签 | 条件 |
| --- | --- |
| 适合 | 技能、方向、城市至少两项匹配，且核心技能差距不超过 1 个等级 |
| 一般 | 方向匹配但技能有明显缺口，或技能匹配但城市/类型不符 |
| 不适合 | 方向不匹配，或核心技能完全缺失 |

### 5.3 指标

```text
Precision@3 = 前 3 个推荐中“适合”的数量 / 3
Precision@5 = 前 5 个推荐中“适合”的数量 / 5
MRR = 1 / 第一个“适合”岗位的排名
nDCG@5 = DCG@5 / IDCG@5
高匹配命中率 = 总分 >= 70 且标注“适合”的样本数 / 标注“适合”的样本数
```

### 5.4 基线

1. 关键词基线：只统计技能名是否出现，不比较等级；
2. 等权覆盖率基线：所有技能权重相同，只算覆盖率；
3. v1.0 当前算法；
4. v2.0 新算法。

### 5.5 验收目标

不设“必须超过基线”的硬阈值，但要求：

- v2.0 的 Top-1 在 4 名演示学生上全部命中；
- v2.0 的 P@3 / MRR 不低于 v1.0；
- 置信度与画像完整度的相关系数 ≥ 0.8（用 30 组样本算）；
- 报告中写明样本规模和局限性，不宣称真实招聘效果。

### 5.6 评估脚本

- 放在 `src/test/java/com/dgut/skillmatch/eval/`；
- 读取测试库种子数据；
- 输出 `docs/pipeline/eval-report-v2.md`；
- 不硬编码质量阈值，只输出指标和对比表。

---

## 6. Windows 实现方案

### 6.1 包结构

```text
com.dgut.skillmatch.recommendation
├── MatchEngine.java          // 门面：compute()
├── SkillScorer.java          // 45 分
├── PreferenceScorer.java     // 20 分
├── BackgroundScorer.java     // 15 分
├── ExperienceScorer.java     // 10 分
├── PotentialScorer.java      // 10 分
├── ConfidenceCalculator.java // 0–1
├── ExplanationBuilder.java   // strengths/gaps/explanation
├── MatchComparator.java      // 排序
├── SkillNormalizer.java      // 技能名归一化（可选）
├── StudentProfile.java
├── JobRequirement.java
└── AlgorithmVersion.java
```

> 如果不想拆太多类，可以保持 `MatchEngine` 单文件，把方法按分区写；但**置信度修正必须单独加测试**。

### 6.2 关键方法签名

```java
public final class MatchEngine {
    public static MatchResult compute(long runId, long studentId,
                                      StudentProfile profile,
                                      JobRequirement requirement) { ... }

    static double skillScore(StudentProfile p, JobRequirement r) { ... }
    static double preferenceScore(StudentProfile p, JobRequirement r) { ... }
    static double backgroundScore(StudentProfile p, JobRequirement r) { ... }
    static double experienceScore(StudentProfile p, JobRequirement r) { ... }
    static double potentialScore(StudentProfile p) { ... }
    static double confidence(StudentProfile p) { ... }
}
```

### 6.3 实现步骤（按顺序）

#### 步骤 1：修置信度（P0）

```java
static double experienceCompleteness(StudentProfile p) {
    return (p.projects().isEmpty() && p.experiences().isEmpty()) ? 0.0 : 1.0;
}
```

补测试：

```java
@Test
void confidenceCountsProjectsAsExperience() {
    StudentProfile profile = profileWith(
        /* skills */ 5,
        /* projects */ 1,
        /* internships */ 0,
        /* preference */ fullPreference());
    assertEquals(1.0, MatchEngine.experienceCompleteness(profile), 1e-9);
    assertTrue(MatchEngine.confidence(profile) >= 0.9);
}
```

#### 步骤 2：修项目质量分（P1）

按 §4.4 表实现，补 4 个用例：

- 2 个完整项目 → 2；
- 1 个完整 + 1 个不完整 → 1.5；
- 只有不完整项目 → 1；
- 无项目 → 0。

#### 步骤 3：技能名归一化（P1，可选）

```java
static String normalizeSkill(String name) {
    String s = name == null ? "" : name.trim().toLowerCase();
    s = s.replace(" ", "").replace("-", "").replace("_", "");
    return switch (s) {
        case "springboot" -> "spring boot";
        case "vuejs" -> "vue";
        case "nodejs" -> "node.js";
        default -> s;
    };
}
```

补测试：

- `"Spring Boot"` 与 `"springboot"` 视为同一技能；
- `"Vue"` 与 `"Vue.js"` 视为同一技能；
- 普通技能不受影响。

#### 步骤 4：空画像保护（P1）

在 `RecommendationService.generate` 中：

```java
if (profile.skills().isEmpty()
        && profile.projects().isEmpty()
        && profile.experiences().isEmpty()
        && profile.preference() == null) {
    throw new BusinessException("BIZ-007", "请先完善画像,再生成推荐");
}
```

补测试：

- 全空画像 → `BIZ-007`；
- 只有技能 → 允许生成；
- 只有项目 → 允许生成。

#### 步骤 5：解释 JSON 加固（P1）

- 保持现有 key 不变；
- `summary` 必须含五维分值；
- `confidence` 用 3 位小数；
- `strengths` / `gaps` 最多 3 条；
- 空优势/差距给明确文案；
- 不允许出现 `null` 字符串。

#### 步骤 6：算法版本升级（P0）

```properties
recommendation.algorithm_version=2.0
```

> P9 更新(2026-12-11)：以上为 v2.0 升级阶段的历史口径；预注册闸门结论后
> `app.properties` 默认已改为 `3.0`，四版本均保留可切换，v2.0 公式与黄金数字不变。

- 新推荐写 `2.0`；
- 历史推荐保留 `1.0`；
- 报告/ PPT 注明“v1.0 修复为 v2.0”。

#### 步骤 7：评估脚本（P1）

- 新增 `Ev02EvaluationTest`；
- 30 组样本；
- 输出 v1.0 vs v2.0 对比；
- 不设硬阈值。

### 6.4 单元测试清单

| 测试类 | 用例数 | 覆盖点 |
| --- | ---: | --- |
| `SkillScorerTest` | 15 | 完全匹配、缺核心、只有加分、等级高于要求、权重边界、无技能 |
| `PreferenceScorerTest` | 12 | 类别/城市/薪资/用工/远程的空、匹配、不匹配、部分重叠 |
| `BackgroundScorerTest` | 10 | 必需/优先/同大类/不限专业/无专业/学历/毕业年份 |
| `ExperienceScorerTest` | 12 | 相关项目/不相关项目/相关实习/任意实习/项目质量 |
| `PotentialScorerTest` | 8 | 广度/深度/证书/多样性 |
| `ConfidenceCalculatorTest` | 10 | 技能完整度/项目完整度/偏好完整度/经历完整度/项目无实习 |
| `MatchEngineTest` | 15 | 总分、排序、等级、解释、纯函数、黄金用例 |
| `SkillNormalizerTest` | 6 | 空格/连字符/别名 |
| `Ev02EvaluationTest` | 1 | 30 组样本评估 |

目标：

- `recommendation` 包行覆盖 ≥ 90%；
- 核心 `MatchEngine` ≥ 95%；
- 全部测试 0 失败、0 错误、0 跳过。

### 6.5 黄金用例

| 用例 | 输入 | 期望 |
| --- | --- | --- |
| G-01 | 张三 → J01 | 技能 39.9、意向 19.0、背景 15.0、经历 10.0、潜力 7.4、总分 91.3、HIGH |
| G-02 | 李四 → J03 | 37.5、19.0、15.0、6.0、5.7、83.2、GOOD；置信度 1.000 |
| G-03 | 王五 → J01 | 17.0、18.0、15.0、0.0、2.0、52.0、LOW |
| G-04 | 赵六 → J04 | 37.5、20.0、15.0、3.5、5.2、81.2、GOOD；置信度 0.925 |
| G-05 | 无技能学生 → 任意岗位 | 技能 0，总分低，置信度低 |
| G-06 | 无偏好学生 → 任意岗位 | 意向 10（中性分） |
| G-07 | 岗位无加分技能 | `preferredCoverage = requiredCoverage` |
| G-08 | 学生等级 5，岗位要求 3 | coverage = 1.0，不额外加分 |
| G-09 | 学生等级 2，岗位要求 3 | coverage = 0.667 |
| G-10 | 项目有、无实习 | `experienceCompleteness = 1.0` |

> 黄金用例的精确数字以 v2.0 实现后第一次全量测试为准；上表是按公式和 v1.0 实测推算的目标值，若实现有 0.1 级差异，以公式为准并更新本文。

### 6.6 与现有代码的集成点

1. `RecommendationService.generate` 继续调用 `MatchEngine.compute(...)`；
2. `MatchResult` 的五维分数字段已经存在，不需要改表；
3. `MatchDetail` 目前只返回 total/confidence/level/strengths/gaps/explanation；如果要在 UI 显示五维分数，给 `MatchDetail` 加字段或新 record，不需要改数据库；
4. `RecommendationRun.algorithmVersion` 从配置读取，改成 `2.0` 即可；
5. `ProfileHasher` 不需要改，除非画像字段变化；
6. `MatchResultDao.insertBatch` 不需要改。

### 6.7 Windows 上的验证命令

```bat
cd skillmatch
set MAVEN_USER_HOME=%TEMP%\skillmatch-maven-home
mvnw.cmd -Dmaven.repo.local=%TEMP%\skillmatch-m2 test
mvnw.cmd -Dmaven.repo.local=%TEMP%\skillmatch-m2 verify
```

算法单元测试不依赖数据库；集成测试需要 3307 的 `skillmatch_test`。

---

## 7. 推荐伪代码

```java
MatchResult compute(long runId, long studentId,
                    StudentProfile p, JobRequirement r) {
    double skill = round1(skillScore(p, r));
    double pref  = round1(preferenceScore(p, r));
    double bg    = round1(backgroundScore(p, r));
    double exp   = round1(experienceScore(p, r));
    double pot   = round1(potentialScore(p));
    double total = round1(skill + pref + bg + exp + pot);
    double conf  = round3(confidence(p));
    MatchLevel level = MatchLevel.fromScore(total);

    List<Map<String,Object>> strengths = strengthItems(p, r);
    List<Map<String,Object>> gaps = gapItems(p, r);
    String explanation = explanation(p, r, skill, pref, bg, exp, pot, total, conf, level);

    return new MatchResult(runId, studentId, r.job().id(),
        dec1(total), dec1(skill), dec1(pref), dec1(bg), dec1(exp), dec1(pot),
        dec3(conf), level,
        JsonUtils.toJson(strengths),
        JsonUtils.toJson(gaps),
        explanation);
}
```

排序：

```java
Comparator<MatchResult> comparator =
    Comparator.comparing(MatchResult::totalScore).reversed()
        .thenComparing(Comparator.comparing(MatchResult::confidence).reversed())
        .thenComparing(Comparator.comparing(
            r -> r.job().publishedAt(),
            Comparator.nullsLast(Comparator.reverseOrder())))
        .thenComparing(MatchResult::jobId);
```

---

## 8. 风险与应对

| 风险 | 影响 | 应对 |
| --- | --- | --- |
| 改置信度后历史分数与旧报告不一致 | 报告数字变化 | 保留 v1.0 历史；报告注明 v2.0 修正 |
| 30 组样本标注主观 | 评估结论不够硬 | 两人独立标注，分歧复核；报告写局限性 |
| 技能别名表不完整 | 项目相关性漏判 | 先覆盖 Spring Boot/Vue/Node.js 等常见别名；后续可配置 |
| 空画像拦截影响演示 | 新用户无法生成 | UI 明确提示先补画像；演示学生都有数据 |
| 算法版本升级后旧结果不可复现 | 历史对比困难 | 保留 v1.0 代码路径或记录版本；报告说明 |
| 大模型输出不稳定 | AI 建议不可信 | LLM 不参与打分；失败降级本地模板 |

---

## 9. 完成定义（DoD）

- [ ] `experienceCompleteness` 改为项目或实习至少一类；
- [ ] 项目质量分按 §4.4 实现；
- [ ] 空画像抛 `BIZ-007`；
- [ ] 技能名归一化至少覆盖 Spring Boot/Vue/Node.js；
- [ ] `recommendation.algorithm_version=2.0`；
- [ ] 新增/修改测试全部通过；
- [ ] `recommendation` 包行覆盖 ≥ 90%，`MatchEngine` ≥ 95%；
- [ ] 4 名演示学生 Top-1 不变；
- [ ] 李四置信度 1.000、赵六 0.925；
- [ ] 30 组评估报告生成；
- [ ] 报告/PPT 使用 v2.0 数字，并注明 v1.0 修正。

---

## 10. 与 v1.0 的差异速查

| 项 | v1.0 | v2.0 |
| --- | --- | --- |
| 五维权重 | 45/20/15/10/10 | 不变 |
| 技能覆盖率 | 加权、75/25 | 不变 |
| 置信度经历完整度 | 只看实习 | **项目或实习至少一类** |
| 项目质量 | 不完整项目 1 分 | 按 §4.4 明确分档 |
| 空画像 | 可生成低分推荐 | **BIZ-007 拦截** |
| 技能名 | 精确匹配 | **归一化 + 常见别名** |
| 算法版本 | 1.0 | **2.0** |
| 评估 | 4 学生 × 10 岗位 | **30 组标注样本** |

---

> 实现时先改 `ConfidenceCalculator`（或 `MatchEngine.experienceCompleteness`），这是最小、最安全、收益最高的一步；然后再做质量分、归一化、空画像保护和评估脚本。每一步都先补测试，再改代码。

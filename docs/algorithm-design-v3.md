# GraphSkill Match：图增强可解释人岗匹配算法（v3.0）

| 项目 | 内容 |
| --- | --- |
| 文档定位 | **算法重设计方案**，面向课程 Demo 的创新与答辩；纯 Java 可实现，不依赖大模型参与打分 |
| 适用代码 | `com.dgut.skillmatch.recommendation` / `com.dgut.skillmatch.graph` |
| 前置版本 | v1.0（当前实现）、v2.0（置信度修正版） |
| 目标版本 | v3.0：技能图谱 + 个性化 PageRank + 最小成本学习路径 + 反事实解释 |
| 与 v2.0 关系 | **v2.0 是安全基线/降级方案，v3.0 是主创新**；v3.0 不可用时回退 v2.0 |
| 权重变化 | 五维总分仍为 100；技能分内部引入图谱亲和度与缺口惩罚，需重新标定 |
| 创新定位 | 课程项目级“组合创新”，参考 ESCO/O*NET/知识图谱推荐/PPR/反事实解释；**不宣称学术首创** |

---

## 0. 为什么需要重新设计

v1.0/v2.0 本质上是一个**多因子打分器**：

- 技能分只看“学生是否恰好有这个技能、等级够不够”；
- 项目/实习相关性靠字符串包含；
- 学习路径是固定 4 步，不是真正的“最短补齐路径”；
- 解释是模板拼接，不能回答“如果补某个技能，分数会怎么变”；
- 评估只有 4 名学生 × 10 个岗位，P@3/P@5 被数据规模锁死。

它能完成课程作业，但**不够“像推荐系统”**，也不够有答辩亮点。

v3.0 要解决三个问题：

1. **技能语言不一致**：学生写“会 Spring Boot”，岗位要求“熟悉 Java 生态、Redis、消息队列”；精确匹配会漏掉相关技能。
2. **补齐路径不具体**：当前只列“差距技能”，没有告诉学生“先学什么、再学什么、要多久”。
3. **解释不可行动**：当前解释说“你缺 RabbitMQ”，但没有说“补到 3 级，分数能涨多少”。

v3.0 的核心思路：

> 把学生、技能、岗位、资源建成一张**技能图谱**，用个性化 PageRank 衡量“图谱亲和度”，用 Dijkstra 求“最小成本补齐路径”，用反事实分析回答“补哪个技能最划算”。

---

## 1. 目标与非目标

### 1.1 目标

| 目标 | 说明 |
| --- | --- |
| 更准 | 对相关技能给部分 credit，不要求字面完全匹配 |
| 更可解释 | 每个分数能追到图谱路径、技能等级、权重、缺口 |
| 更可行动 | 输出“补哪个技能、走哪条路径、预计多久、分数涨多少” |
| 更稳 | 图谱缺失/为空时自动回退 v2.0，不阻塞主流程 |
| 可评估 | 30 组标注样本、基线对比、消融实验、公平性检查 |
| 可演示 | 4 名演示学生能稳定展示高/中/低匹配与反事实建议 |
| 可实现 | 纯 Java 21，70 个技能节点、约 200 条边，计算量很小 |

### 1.2 非目标

- 不做协同过滤：没有真实投递/点击行为数据；
- 不做深度学习排序：样本太少，训练不可复现；
- 不让大模型打分或排名；
- 不承诺真实招聘效果；
- 不做简历 OCR、人脸/声纹识别；
- 不宣称“学术首创”或“行业领先”。

---

## 2. 参考开源与研究

| 参考 | 用什么 | 不用什么 |
| --- | --- | --- |
| **ESCO**（欧洲技能、能力、资格与职业分类） | 技能分类、替代标签、技能关系 | 不直接引入完整 ESCO 数据，太大 |
| **O*NET**（美国职业信息网络） | 技能/能力/工作活动的结构化思想 | 不做完整职业画像 |
| **JGraphT** | 图算法参考（最短路径、PageRank） | 课程项目可自写轻量实现，避免重依赖 |
| **RecBole** | 推荐系统评估协议、数据集划分 | 不引入完整框架 |
| **LightFM** | 内容/协同混合推荐思想 | 不训练矩阵分解模型 |
| **KGCN / KGAT** | 知识图谱推荐的思想 | 不做图神经网络 |
| **Personalized PageRank** | 图谱亲和度计算 | 不做大规模 web 图 |
| **反事实解释**（Wachter et al.） | “改变哪个输入会改变结果” | 不做因果推断 |
| **学习路径推荐** | 先修关系、最短路径、资源时长 | 不做知识追踪 |

> 说明：这些是**思想参考**，不是直接复制代码。报告中要写“参考……思想，自行实现轻量版”，不要写“基于某开源项目二次开发”，除非确实引入了依赖。

---

## 3. 总体架构

```text
┌─────────────────────────────────────────────────────────────┐
│ 数据层                                                       │
│ students / student_skills / projects / experiences / jobs   │
│ job_skills / skill_aliases / skill_relations / resources    │
└───────────────────────────┬─────────────────────────────────┘
                            │
┌───────────────────────────▼─────────────────────────────────┐
│ 图构建层                                                     │
│ SkillGraph: 节点(技能/岗位/类别/资源) + 边(先修/相关/共现) │
│ GraphLoader: 从 DB 加载；空图时标记 graphReady=false        │
└───────────────────────────┬─────────────────────────────────┘
                            │
┌───────────────────────────▼─────────────────────────────────┐
│ 匹配层                                                       │
│ 1. 候选生成：PUBLISHED 岗位                                  │
│ 2. 技能分：精确覆盖率 + 图谱亲和度 - 缺口惩罚               │
│ 3. 五维评分：技能/意向/背景/经历/潜力                        │
│ 4. 置信度：画像完整度                                        │
│ 5. 排序：总分/置信度/发布时间/jobId                          │
└───────────────────────────┬─────────────────────────────────┘
                            │
┌───────────────────────────▼─────────────────────────────────┐
│ 解释层                                                       │
│ 优势/差距 + 图谱路径 + 反事实分析 + 学习路径                │
│ LLM 只负责把结构化结果写成自然语言（可选，不参与打分）      │
└───────────────────────────┬─────────────────────────────────┘
                            │
┌───────────────────────────▼─────────────────────────────────┐
│ 评估层                                                       │
│ 30 组标注样本 / 关键词基线 / 等权基线 / v1 / v2 / v3        │
│ P@3、P@5、MRR、nDCG@5、高匹配命中率、公平性、解释忠实度     │
└─────────────────────────────────────────────────────────────┘
```

---

## 4. 图模型设计

### 4.1 节点

| 节点类型 | 示例 | 来源 |
| --- | --- | --- |
| `Skill` | Java、MySQL、Spring Boot、Redis、Vue | `skills` 表 |
| `Job` | J01 Java 后端开发实习生 | `jobs` 表 |
| `Category` | 后端开发、前端开发 | `job_categories` 表 |
| `Major` | 计算机科学与技术、软件工程 | `majors` 表 |
| `Resource` | Java 语言基础与面向对象 | `learning_resources` 表 |
| `Student` | 张三、李四 | `students` 表（动态，不入静态图） |

### 4.2 边

| 边类型 | 方向 | 权重 | 说明 |
| --- | --- | --- | --- |
| `JOB_REQUIRES_SKILL` | Job → Skill | `job_skills.weight / 3` | 必需技能 |
| `JOB_PREFERS_SKILL` | Job → Skill | `0.5 × weight / 3` | 加分技能 |
| `JOB_IN_CATEGORY` | Job → Category | 1.0 | 岗位类别 |
| `SKILL_PREREQUISITE_OF` | Skill → Skill | 1.0 | 先修关系，如 Java → Spring Boot |
| `SKILL_RELATED_TO` | Skill ↔ Skill | 0.6 | 相关技能，如 React ↔ Vue |
| `SKILL_CO_OCCURS` | Skill ↔ Skill | `cooccur / maxCooccur` | 岗位/项目/资源中共现 |
| `RESOURCE_TEACHES_SKILL` | Resource → Skill | `1 / (1 + hours/10)` | 资源教会技能 |
| `STUDENT_HAS_SKILL` | Student → Skill | `level / 5` | 学生掌握 |
| `STUDENT_PROJECT_USES_SKILL` | Student → Skill | 0.5 / 项目 | 项目使用 |
| `STUDENT_INTERNSHIP_USES_SKILL` | Student → Skill | 0.7 / 实习 | 实习使用 |
| `STUDENT_PREFERS_CATEGORY` | Student → Category | 1.0 | 求职偏好 |

### 4.3 图构建流程

```text
1. 从 skills 加载节点；
2. 从 skill_aliases 加载别名，归一化到同一 skill_id；
3. 从 skill_relations 加载 PREREQUISITE / RELATED / CO_OCCURS 边；
4. 从 job_skills 加载岗位-技能边；
5. 从 student_skills / projects / experiences 加载学生-技能边（运行时）；
6. 从 learning_resources 加载资源-技能边；
7. 归一化边权到 [0,1]；
8. 校验：技能 id 存在、无自环、无重复边、权重非负；
9. graphReady = true；否则 graphReady = false，回退 v2.0。

`graphReady` 的最低条件：

- 技能节点 ≥ 20；
- 边数 ≥ 20；
- 至少有 5 条 `PREREQUISITE` 边；
- 至少有 5 条 `RELATED` 边；
- 所有关联技能 id 存在。

不满足则不启用 v3，避免“半张图”给出不稳定结果。
```

### 4.4 图数据规模

- 70 个技能节点；
- 10 个岗位类别；
- 10 个专业；
- 13 个岗位；
- 12 个学习资源；
- 约 20–30 条先修边、20–30 条相关边、30–50 条共现边；
- 总边数 < 200。

计算量极小，Java 内存图足够。

---

## 5. 核心算法

### 5.1 候选生成

只对 `PUBLISHED` 岗位生成候选：

```text
candidates = jobs.filter(status == PUBLISHED)
```

硬过滤（可选）：

- 岗位类别与学生偏好完全不一致 → 仍保留，但意向分 0；
- 学历不满足 → 仍保留，但背景分 0；
- 不做硬过滤，避免把“可成长”岗位全部排除。

### 5.2 技能图谱亲和度（PPR）

#### 5.2.1 个性化向量

对学生 `u`，构造技能个性化向量 `p`：

```text
p(s) = α × level(s)/5
     + β × projectUse(s)
     + γ × internshipUse(s)
```

- `level(s)`：学生该技能等级，0–5；
- `projectUse(s)`：项目技术栈中出现该技能记 1，最多 1；多个项目不重复累加，避免项目多的学生权重过大；
- `internshipUse(s)`：实习描述中出现该技能记 1，最多 1；
- `α + β + γ = 1`，默认 `α=0.6, β=0.25, γ=0.15`；
- `p` 归一化到 sum=1；
- 如果学生没有任何技能/项目/实习，`p` 为空，PPR 直接返回全 0，技能分走精确覆盖的 0。


#### 5.2.2 PPR 迭代

```text
r^(0) = p
r^(k+1) = (1-d) × p + d × W × r^(k)
```

- `d = 0.85`；
- `W`：列归一化的技能图转移矩阵；
- `RELATED` / `CO_OCCURS` 在加载时视为**无向边**：数据库只存一行，内存中加双向边；
- `PREREQUISITE` 是**有向边**：只按 from → to 传播；
- 如果存在环，PPR 仍会收敛（列随机矩阵），但 Dijkstra 需要跳过已访问节点，避免死循环。

- 终止条件：`||r^(k+1) - r^(k)||_1 < 1e-6` 或 50 次；
- 输出 `r(s)`，每个学生一组。

#### 5.2.3 归一化

PPR 值是概率分布，直接用会偏小。归一化：

```text
affinity(s) = r(s) / max_{s'} r(s')
```

映射到 [0,1]。如果所有 `r(s)=0`，则 `affinity(s)=0`。

#### 5.2.4 图谱覆盖

对岗位 `j`：

```text
graphRequiredCoverage(j) =
    Σ_{s ∈ required(j)} weight(s) × affinity(s)
    / Σ_{s ∈ required(j)} weight(s)

graphPreferredCoverage(j) =
    Σ_{s ∈ preferred(j)} weight(s) × affinity(s)
    / Σ_{s ∈ preferred(j)} weight(s)

graphCoverage(j) =
    0.75 × graphRequiredCoverage(j) + 0.25 × graphPreferredCoverage(j)
```

如果岗位没有加分技能：

```text
graphPreferredCoverage = graphRequiredCoverage
```

如果图数据不可用：

```text
graphCoverage = exactCoverage
```

即自动回退 v2.0。

### 5.3 精确覆盖率

沿用 v1/v2：

```text
coverage(s) = min(level(s) / minLevel(s), 1.0)   学生有该技能
coverage(s) = 0                                   学生没有该技能

requiredCoverage = Σ(weight × coverage) / Σ(weight)
preferredCoverage = Σ(weight × coverage) / Σ(weight)
exactCoverage = 0.75 × requiredCoverage + 0.25 × preferredCoverage
```

### 5.4 技能分（45 分）

```text
skillScore = 45 × (0.7 × exactCoverage + 0.3 × graphCoverage) - gapPenalty
```

其中：

```text
gapPenalty = 5 × (1 - requiredCoverage)
```

- `requiredCoverage=1` → penalty 0；
- `requiredCoverage=0` → penalty 5；
- 最多扣 5 分，避免“缺一个技能就全盘否定”。

**为什么是 0.7/0.3？**

- 精确覆盖是主信号，保证“会就是会”；
- 图谱亲和度是辅助信号，给相关技能部分 credit；
- 0.3 的图权重足以体现创新，但不至于让“完全不会”靠相关技能拿高分；
- 可配置 `graph.weight`，默认 0.3。

**为什么加 gapPenalty？**

- 当前 v1 可能出现“缺核心技能但其他维度高，总分仍然不错”；
- 缺口惩罚让“核心技能缺失”更明确地反映在技能分；
- 最多 5 分，不会让分数断崖式下跌。

### 5.5 其他四维

保持 v1/v2 的 20/15/10/10：

| 维度 | 分值 | 说明 |
| --- | ---: | --- |
| 求职意向 | 20 | 类别 6、城市 6、薪资 4、用工 2、远程 2 |
| 专业背景 | 15 | 专业 7、学历 5、毕业年份 3 |
| 项目实习 | 10 | 相关项目 4、相关实习 4、项目质量 2 |
| 成长潜力 | 10 | 广度 3、等级 3、证书 2、多样性 2 |

### 5.6 硬约束与匹配等级

在总分计算后，应用两条“软硬约束”：

#### 5.6.1 核心技能缺口

如果岗位必需技能中存在 `weight >= 2.5` 且学生等级为 0 的技能：

```text
totalScore -= 2   // 最多一次，避免重复扣
```

#### 5.6.2 学历/毕业年份硬门槛

如果岗位要求学历且学生不满足：

```text
totalScore -= 5
```

如果毕业年份不在岗位区间：

```text
totalScore -= 3
```

> 这些是“软扣分”，不是硬过滤；保证学生仍能看到岗位并了解差距。

#### 5.6.3 匹配等级

| 总分 | 等级 | 代码 |
| --- | --- | --- |
| 85–100 | 高匹配 | HIGH |
| 70–84.9 | 较高匹配 | GOOD |
| 55–69.9 | 中等匹配 | MEDIUM |
| 0–54.9 | 待提升 | LOW |

### 5.7 置信度

沿用 v2.0 修正后的公式：

```text
confidence =
    0.35 × skillCompleteness
  + 0.25 × projectCompleteness
  + 0.20 × preferenceCompleteness
  + 0.20 × experienceCompleteness
```

其中：

```text
experienceCompleteness =
    1.0  项目数 + 实习数 >= 1
    0.0  项目数 + 实习数 = 0
```

新增一个**图谱置信度**（不参与排序，只用于解释）：

```text
graphConfidence =
    graphCoverage / max(exactCoverage, 0.01)
```

- 如果图谱缺失，`graphCoverage = exactCoverage`，`graphConfidence = 1.0`；
- 如果图谱给出很多“相关但不精确”的 credit，`graphConfidence > 1`，提示“图谱推断成分较高”。

### 5.8 优势/差距

对岗位每条技能：

```text
coverage = min(level / minLevel, 1.0)
```

- `coverage >= 0.8` 且 `level >= minLevel` → 优势候选；
- `coverage < 0.8` → 差距候选；
- 学生没有该技能 → 差距候选。

优势按 `weight × coverage` 降序，最多 3 条；  
差距按 `weight × (1 - coverage)` 降序，最多 3 条。

新增**图谱路径证据**：

- 对每个差距技能，找学生已掌握技能到该技能的最短路径；
- 路径长度 ≤ 3 时，作为“可补齐证据”展示；
- 路径长度 > 3 或无路径，提示“建议直接系统学习”。

### 5.9 最小成本学习路径（Dijkstra）

#### 5.9.1 目标

给定学生 `u` 和目标岗位 `j`：

1. 取差距技能集合 `G`（coverage < 0.8 的岗位技能）；
2. 对每个 `g ∈ G`，在技能先修图上找从“学生已掌握技能”到 `g` 的最短路径；
3. 路径成本 = 边成本之和；
4. 输出 4–6 步学习路径，每步 = 技能 + 资源 + 预计时长。

#### 5.9.2 边成本

```text
cost(edge) = 1 + estimatedHours(targetSkill) / 100
```

- `estimatedHours` 来自 `learning_resources`；
- 没有资源时默认 8 小时；
- 成本范围约 1.08–1.5。

#### 5.9.3 Dijkstra

```text
dist[v] = ∞
dist[source] = 0
priorityQueue = {(0, source)}
while queue not empty:
    (d, u) = pop min
    if d > dist[u]: continue
    for each edge (u, v, w):
        if dist[u] + w < dist[v]:
            dist[v] = dist[u] + w
            parent[v] = u
            push (dist[v], v)
```

- 起点：学生已掌握技能（level >= 2）；
- 终点：差距技能；
- 如果多个起点，使用多源 Dijkstra（超级源点）；
- 记录 `parent` 还原路径。

#### 5.9.4 路径组合

- 每个差距技能取一条最短路径；
- 合并路径，去重技能；
- 最多 6 步；
- 如果不足 4 步，补优势技能巩固步骤；
- 如果超过 6 步，按“总分提升/学习成本”排序截断。

#### 5.9.5 示例

张三 → J01：

```text
差距：RabbitMQ（level 1，要求 2）、Linux（level 2，要求 3）、Redis（level 2，要求 3）
路径：
  Java → Spring Boot → RabbitMQ（资源：消息队列入门，8h）
  Linux → Docker（资源：Linux 基础，8h）
  Redis → Redis 进阶（资源：Redis 核心概念，8h）
```

输出 4 步：

1. RabbitMQ：消息队列入门，8h；
2. Linux：Linux 基础与 Shell，8h；
3. Redis：Redis 核心概念与实践，8h；
4. Spring Boot：Spring Boot 入门实战，24h（巩固）。

### 5.10 反事实解释

#### 5.10.1 目标

回答学生最关心的问题：

> “我补哪个技能最划算？补了之后分数能涨多少？”

#### 5.10.2 方法

对每个差距技能 `g`：

1. 复制学生画像；
2. 把 `g` 的等级提升到 `min(level+1, 5)`；如果 level=0，设为 3；
3. 重新计算 `totalScore`；
4. `delta = newScore - oldScore`；
5. 记录 `delta` 和 `newScore`。

对每个优势技能，也可以做“降一级”的反事实，但演示只需要“补差距”。

#### 5.10.3 输出

```json
{
  "skill": "RabbitMQ",
  "currentLevel": 1,
  "targetLevel": 3,
  "currentScore": 91.3,
  "predictedScore": 94.1,
  "delta": 2.8
}
```

展示文案：

```text
如果把 RabbitMQ 从 1 级补到 3 级，匹配分预计从 91.3 提升到 94.1（+2.8）。
```

#### 5.10.4 忠实度

- 必须重新计算，不用线性近似；
- 如果 delta <= 0，不展示或标注“该技能提升对当前岗位影响很小”；
- 反事实只用于建议，不改变真实推荐结果。

### 5.11 排序与去重

```text
1. totalScore 降序；
2. confidence 降序；
3. publishedAt 降序；
4. jobId 升序。
```

去重：

- 同一岗位只保留一条；
- 同一公司多个岗位不去重（允许）；
- 同一岗位类别不去重（允许）。

### 5.12 算法版本

```text
algorithm_version = "3.0"
```

- 新推荐写 3.0；
- v1.0/v2.0 历史保留；
- 报告可对比 v1/v2/v3。

---

## 6. 数学定义汇总

### 6.1 符号

| 符号 | 含义 |
| --- | --- |
| `S` | 技能集合 |
| `J` | 岗位集合 |
| `u` | 学生 |
| `j` | 岗位 |
| `w_js` | 岗位技能权重 |
| `l_us` | 学生技能等级 |
| `m_js` | 岗位最低等级 |
| `cov(u,s,j)` | 技能覆盖率 |
| `aff(u,s)` | 图谱亲和度 |
| `G` | 技能图谱 |
| `p_u` | 个性化向量 |
| `r_u` | PPR 结果 |
| `d` | 阻尼系数 0.85 |

### 6.2 公式

```text
cov(u,s,j) = min(l_us / m_js, 1.0)   if l_us > 0
cov(u,s,j) = 0                       if l_us = 0

requiredCoverage(u,j) =
    Σ_{s ∈ R(j)} w_js × cov(u,s,j) / Σ_{s ∈ R(j)} w_js

preferredCoverage(u,j) =
    Σ_{s ∈ P(j)} w_js × cov(u,s,j) / Σ_{s ∈ P(j)} w_js

exactCoverage(u,j) =
    0.75 × requiredCoverage + 0.25 × preferredCoverage

graphCoverage(u,j) =
    0.75 × Σ_{s ∈ R(j)} w_js × aff(u,s) / Σ w_js
  + 0.25 × Σ_{s ∈ P(j)} w_js × aff(u,s) / Σ w_js

skillScore(u,j) =
    45 × (0.7 × exactCoverage + 0.3 × graphCoverage)
  - 5 × (1 - requiredCoverage)

totalScore(u,j) =
    skillScore + preferenceScore + backgroundScore
  + experienceScore + potentialScore
  - hardPenalty
```

### 6.3 复杂度

| 步骤 | 复杂度 | 规模 |
| --- | --- | --- |
| 图构建 | `O(V+E)` | 70 节点、200 边 |
| PPR | `O(iterations × E)` | 20 × 200 = 4k |
| 岗位评分 | `O(J × S)` | 10 × 70 = 700 |
| Dijkstra | `O((V+E) log V)` | 每个 gap 一次 |
| 反事实 | `O(gaps × J × S)` | 3 × 10 × 70 = 2.1k |
| 总计 | 极小 | 毫秒级 |

---

## 7. 数据模型变更

### 7.1 新增表

```sql
CREATE TABLE skill_aliases (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  skill_id    BIGINT UNSIGNED NOT NULL,
  alias       VARCHAR(100) NOT NULL,
  source      VARCHAR(50) NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_skill_alias (alias),
  KEY idx_alias_skill (skill_id),
  CONSTRAINT fk_alias_skill
    FOREIGN KEY (skill_id) REFERENCES skills(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE skill_relations (
  id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  from_skill_id  BIGINT UNSIGNED NOT NULL,
  to_skill_id    BIGINT UNSIGNED NOT NULL,
  relation_type  ENUM('PREREQUISITE','RELATED','CO_OCCURS') NOT NULL,
  weight         DECIMAL(3,2) NOT NULL DEFAULT 1.0,
  source         VARCHAR(50) NULL,
  created_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_relation (from_skill_id, to_skill_id, relation_type),
  KEY idx_relation_to (to_skill_id, relation_type),
  CONSTRAINT fk_rel_from
    FOREIGN KEY (from_skill_id) REFERENCES skills(id) ON DELETE CASCADE,
  CONSTRAINT fk_rel_to
    FOREIGN KEY (to_skill_id) REFERENCES skills(id) ON DELETE CASCADE,
  CONSTRAINT chk_rel_weight CHECK (weight BETWEEN 0 AND 1),
  CONSTRAINT chk_rel_no_self CHECK (from_skill_id <> to_skill_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
```

### 7.2 种子关系（示例）

| from | to | type | weight |
| --- | --- | --- | ---: |
| Java | Spring Boot | PREREQUISITE | 1.0 |
| Java | MyBatis | PREREQUISITE | 1.0 |
| Java | JUnit | PREREQUISITE | 1.0 |
| SQL | MySQL | PREREQUISITE | 1.0 |
| MySQL | Redis | RELATED | 0.6 |
| Java | RabbitMQ | RELATED | 0.6 |
| Python | Pandas | PREREQUISITE | 1.0 |
| Python | PyTorch | PREREQUISITE | 1.0 |
| JavaScript | Vue | PREREQUISITE | 1.0 |
| JavaScript | React | PREREQUISITE | 1.0 |
| HTML | CSS | RELATED | 0.8 |
| React | Vue | RELATED | 0.6 |
| JUnit | Postman | RELATED | 0.6 |
| Linux | Docker | PREREQUISITE | 1.0 |
| Docker | Kubernetes | PREREQUISITE | 1.0 |
| Git | CI/CD | RELATED | 0.6 |
| 数据结构 | 算法 | PREREQUISITE | 1.0 |
| 计算机网络 | Linux | RELATED | 0.5 |
| 机器学习 | 深度学习 | PREREQUISITE | 1.0 |

### 7.3 别名（示例）

| alias | skill |
| --- | --- |
| SpringBoot | Spring Boot |
| Spring Boot | Spring Boot |
| Vue.js | Vue |
| VueJS | Vue |
| NodeJS | Node.js |
| Node.js | Node.js |
| scikit-learn | scikit-learn |
| sklearn | scikit-learn |

### 7.4 现有表不需要改

- `jobs` / `job_skills` / `job_majors`：已有权重、min_level；
- `student_skills` / `student_projects` / `student_experiences`：已有画像；
- `learning_resources`：已有 skill_id、estimated_hours；
- `recommendation_runs`：已有 algorithm_version；
- `match_results`：已有五维分数、confidence、strengths/gaps/explanation。

---

## 8. Java 实现设计

### 8.1 包结构

```text
com.dgut.skillmatch.graph
├── SkillGraph.java
├── GraphEdge.java
├── RelationType.java
├── GraphLoader.java
├── PersonalizedPageRank.java
└── LearningPathFinder.java

com.dgut.skillmatch.recommendation
├── MatchEngine.java          // v2 兼容
├── GraphMatchEngine.java     // v3 主实现
├── GraphSkillScorer.java
├── CounterfactualAnalyzer.java
├── MatchExplanation.java
├── MatchComparator.java
├── StudentProfile.java
├── JobRequirement.java
└── AlgorithmVersion.java
```

### 8.2 核心接口

```java
public interface MatchEngine {
    MatchResult compute(long runId, long studentId,
                        StudentProfile profile,
                        JobRequirement requirement);
}

public final class GraphMatchEngine implements MatchEngine {
    private final SkillGraph graph;
    private final PersonalizedPageRank ppr;
    private final LearningPathFinder pathFinder;
    private final CounterfactualAnalyzer counterfactual;

    @Override
    public MatchResult compute(long runId, long studentId,
                               StudentProfile profile,
                               JobRequirement requirement) {
        Map<Long, Double> affinity = ppr.run(graph, personalization(profile));
        double skill = skillScore(profile, requirement, affinity);
        double pref = preferenceScore(profile, requirement);
        double bg = backgroundScore(profile, requirement);
        double exp = experienceScore(profile, requirement);
        double pot = potentialScore(profile);
        double total = round1(skill + pref + bg + exp + pot - hardPenalty(profile, requirement));
        double conf = confidence(profile);
        // strengths/gaps/explanation/path/counterfactual
        ...
    }
}
```

### 8.3 SkillGraph

```java
public final class SkillGraph {
    private final Map<Long, String> skillNames;
    private final Map<Long, List<GraphEdge>> outgoing;
    private final Map<Long, List<GraphEdge>> incoming;
    private final boolean ready;

    public boolean isReady() { return ready; }
    public List<GraphEdge> outgoing(long skillId) { ... }
    public List<GraphEdge> incoming(long skillId) { ... }
    public Set<Long> skillIds() { ... }
    public String skillName(long skillId) { ... }
}
```

### 8.4 PersonalizedPageRank

```java
public final class PersonalizedPageRank {
    public Map<Long, Double> run(SkillGraph graph,
                                 Map<Long, Double> personalization,
                                 double damping,
                                 int maxIterations,
                                 double tolerance) {
        Map<Long, Double> rank = new HashMap<>(personalization);
        for (int i = 0; i < maxIterations; i++) {
            Map<Long, Double> next = new HashMap<>();
            double diff = 0.0;
            for (Long skillId : graph.skillIds()) {
                double sum = 0.0;
                for (GraphEdge e : graph.incoming(skillId)) {
                    double outSum = graph.outgoing(e.from()).stream()
                        .mapToDouble(GraphEdge::weight).sum();
                    if (outSum > 0) {
                        sum += rank.getOrDefault(e.from(), 0.0)
                             * e.weight() / outSum;
                    }
                }
                double value = (1 - damping) * personalization.getOrDefault(skillId, 0.0)
                             + damping * sum;
                next.put(skillId, value);
                diff += Math.abs(value - rank.getOrDefault(skillId, 0.0));
            }
            rank = next;
            if (diff < tolerance) break;
        }
        return normalize(rank);
    }
}
```

### 8.5 GraphSkillScorer

```java
public final class GraphSkillScorer {
    public double score(StudentProfile p, JobRequirement r,
                        Map<Long, Double> affinity) {
        double exact = exactCoverage(p, r);
        double graph = graphCoverage(r, affinity);
        double required = requiredCoverage(p, r);
        double raw = 45.0 * (0.7 * exact + 0.3 * graph);
        double penalty = 5.0 * (1.0 - required);
        return Math.max(0.0, raw - penalty);
    }
}
```

### 8.6 LearningPathFinder

```java
public final class LearningPathFinder {
    public List<PathStep> find(StudentProfile p, JobRequirement r, SkillGraph graph) {
        Set<Long> sources = p.skills().stream()
            .filter(s -> s.level() >= 2)
            .map(StudentSkill::skillId)
            .collect(Collectors.toSet());
        List<PathStep> steps = new ArrayList<>();
        for (Gap gap : gaps(p, r)) {
            Path path = dijkstra(graph, sources, gap.skillId());
            steps.addAll(toSteps(path, gap));
        }
        return mergeAndLimit(steps, 4, 6);
    }
}
```

### 8.7 CounterfactualAnalyzer

```java
public final class CounterfactualAnalyzer {
    public List<Counterfactual> analyze(StudentProfile p, JobRequirement r,
                                       GraphMatchEngine engine, int topN) {
        double base = engine.totalScore(p, r);
        List<Counterfactual> result = new ArrayList<>();
        for (Gap gap : gaps(p, r)) {
            StudentProfile improved = withLevel(p, gap.skillId(), 3);
            double next = engine.totalScore(improved, r);
            result.add(new Counterfactual(gap.skillId(), gap.level(), 3,
                                          base, next, next - base));
        }
        return result.stream()
            .sorted(Comparator.comparingDouble(Counterfactual::delta).reversed())
            .limit(topN)
            .toList();
    }
}
```

### 8.8 与现有服务的集成

```java
public GenerationResult generate(Session session, long studentId) {
    ...
    MatchEngine engine = graph.isReady()
        ? new GraphMatchEngine(graph, ...)
        : new MatchEngine(); // v2 fallback
    for (Job job : candidates) {
        all.add(engine.compute(0, studentId, profile, requirement));
    }
    ...
}
```

配置：

```properties
recommendation.strategy=auto
graph.enabled=true
graph.ppr.damping=0.85
graph.ppr.max_iterations=50
graph.ppr.tolerance=0.000001
graph.weight=0.3
```

`auto`：图可用用 v3，否则 v2。

---

## 9. 测试与评估

### 9.1 单元测试

| 测试类 | 用例 | 覆盖点 |
| --- | ---: | --- |
| `SkillGraphTest` | 10 | 节点/边/自环/重复边/权重/空图 |
| `PersonalizedPageRankTest` | 10 | 收敛/确定性/个性化/空图/单节点/环 |
| `GraphSkillScorerTest` | 15 | 精确/图谱/缺口惩罚/回退/边界 |
| `LearningPathFinderTest` | 12 | 最短路径/多源/无路径/环/成本/4–6 步 |
| `CounterfactualAnalyzerTest` | 8 | delta 正/零/负/排序/忠实度 |
| `GraphMatchEngineTest` | 15 | 五维/总分/等级/解释 JSON |
| `GraphGoldenTest` | 4 | 张三/李四/王五/赵六 |
| `Ev03EvaluationTest` | 1 | 30 组样本评估 |

### 9.2 黄金用例

| 用例 | 输入 | 期望 |
| --- | --- | --- |
| G-01 | 张三 → J01 | 总分 ≥ 90，HIGH；Top-1 |
| G-02 | 李四 → J03 | 总分 ≥ 80，GOOD；置信度 1.000 |
| G-03 | 王五 → J01 | 总分 < 55，LOW；置信度 < 0.5 |
| G-04 | 赵六 → J04 | 总分 ≥ 80，GOOD；置信度 0.925 |
| G-05 | 无技能学生 | 技能分 0，总分低，置信度低 |
| G-06 | 无偏好学生 | 意向分 10（中性） |
| G-07 | 图谱为空 | 回退 v2，结果与 v2 一致 |
| G-08 | 缺核心技能 | gapPenalty 生效，总分下降 |
| G-09 | 相关技能 | 图谱亲和度给部分 credit |
| G-10 | 反事实 | 提升 RabbitMQ 后 delta > 0 |

### 9.3 评估样本

30 组：

- 5 名学生 × 6 个岗位；
- 每名学生 6 个岗位：2 相关、2 部分相关、2 不相关；
- 学生覆盖：后端高匹配、前端、低匹配、数据分析、算法；
- 岗位覆盖：后端、前端、数据分析、算法、测试、运维、产品、运营、嵌入式。

### 9.4 指标

```text
Precision@3 = 前 3 个推荐中“适合”的数量 / 3
Precision@5 = 前 5 个推荐中“适合”的数量 / 5
MRR = 1 / 第一个“适合”岗位的排名
nDCG@5 = DCG@5 / IDCG@5
高匹配命中率 = 总分 >= 70 且标注“适合”的样本数 / 标注“适合”的样本数
```

### 9.5 基线

1. 关键词基线：只统计技能名出现，不比较等级；
2. 等权覆盖率基线：所有技能权重相同；
3. v1.0 当前算法；
4. v2.0 置信度修正版；
5. v3.0 GraphSkill Match。

### 9.6 消融实验

| 变体 | 说明 |
| --- | --- |
| v3-full | 完整 v3 |
| v3-no-ppr | 去掉图谱亲和度，只用精确覆盖 |
| v3-no-gap | 去掉缺口惩罚 |
| v3-no-path | 去掉学习路径 |
| v3-no-counterfactual | 去掉反事实（只影响解释，不影响排序） |

### 9.7 公平性检查

- 模型输入不含性别、年龄、民族、籍贯、院校背景；
- 反事实测试：修改姓名/学号等字段，分数不变；
- 报告写明“算法不使用敏感特征，但不能保证社会层面完全公平”。

### 9.8 解释忠实度

- 邀请 2–3 名同学对 10 条解释打分（1–5 分）：
  - 分数是否与解释一致；
  - 优势/差距是否真实；
  - 反事实 delta 是否可复现；
  - 学习路径是否可执行。
- 目标：平均 ≥ 4 分。

### 9.9 验收目标

- v3 的 Top-1 在 4 名演示学生上全部命中；
- v3 的 P@3 / MRR 不低于 v2；
- v3 的 P@3 不低于关键词基线；
- 李四置信度 1.000、赵六 0.925；
- 解释忠实度平均 ≥ 4；
- 30 组评估报告生成；
- 不宣称“显著优于”或“真实招聘效果”。

---

## 10. 迁移与兼容

### 10.1 版本策略

| 版本 | 说明 | 用途 |
| --- | --- | --- |
| v1.0 | 当前实现 | 历史结果、基线 |
| v2.0 | 置信度修正、质量分、空画像保护 | 安全基线、降级 |
| v3.0 | 图谱 + PPR + 学习路径 + 反事实 | 主创新 |

### 10.2 回退策略

```text
if graph.isReady():
    engine = GraphMatchEngine
else:
    engine = MatchEngineV2
```

- 图表缺失/为空/加载失败 → 回退 v2；
- PPR 不收敛 → 使用最后一次迭代结果，记录告警；
- Dijkstra 无路径 → 直接推荐目标技能；
- 反事实计算异常 → 不展示 delta，不影响推荐。

### 10.3 数据库迁移

- 新增 `skill_aliases`、`skill_relations`；
- 不改现有表；
- `schema.sql` 增加 2 张表；
- `seed.sql` 增加别名和关系；
- `SchemaInitializer` 自动建表；
- 老库升级时执行 `ALTER`/`CREATE IF NOT EXISTS`，不删数据。

### 10.4 配置

```properties
recommendation.algorithm_version=3.0
recommendation.strategy=auto
graph.enabled=true
graph.ppr.damping=0.85
graph.ppr.max_iterations=50
graph.ppr.tolerance=0.000001
graph.weight=0.3
graph.gap_penalty=5
```

---

## 11. 演示脚本（5–8 分钟）

### 11.1 学生视角（张三）

1. 登录 `student01`；
2. 展示画像：Java 4、MySQL 4、Spring Boot 3、Redis 2、RabbitMQ 1；
3. 生成推荐：Top-1 J01 Java 后端 91.3；
4. 打开匹配详情：
   - 五维分数；
   - 优势：Java、MySQL、Spring Boot；
   - 差距：RabbitMQ、Linux、Redis；
   - 图谱路径：Java → Spring Boot → RabbitMQ；
   - 反事实：RabbitMQ 补到 3 级，预计 +2.8；
5. 生成学习路径：4 步，带资源和时长；
6. AI 助手：本地降级建议；
7. 收藏岗位 / 提交意向。

### 11.2 低匹配视角（王五）

1. 登录 `student03`；
2. 展示画像：Java 2、MySQL 2、C 2、Git 2；
3. 推荐：J01 52.0，LOW；
4. 差距：Spring Boot、Redis、RabbitMQ、Linux；
5. 学习路径：从 Java → Spring Boot → Redis；
6. 反事实：补 Spring Boot 到 3 级，预计 +X。

### 11.3 老师视角

1. 登录 `advisor`；
2. 数据看板：技能采纳榜、岗位需求榜；
3. 进入已授权学生（张三）画像；
4. 查看推荐、学习路径、AI 辅导；
5. 退出学生工作区。

### 11.4 管理员视角

1. 登录 `admin`；
2. 岗位管理：新建草稿 → 发布 → 归档；
3. 技能/专业/类别字典；
4. 用户管理：启用/停用；
5. 收藏与意向只读；
6. 审计日志。

---

## 12. 风险与应对

| 风险 | 影响 | 应对 |
| --- | --- | --- |
| 图谱数据太少 | PPR 退化 | 至少 20 条先修 + 20 条相关 + 30 条共现；空图回退 v2 |
| PPR 不稳定 | 分数抖动 | 固定迭代/容差；确定性测试；归一化 |
| 缺口惩罚改变 Top-1 | 演示翻车 | 用黄金用例回归；必要时调 `gap_penalty` |
| 学习路径太长 | 学生不愿执行 | 限制 4–6 步；按成本排序 |
| 反事实 delta 为负 | 解释尴尬 | 只展示 delta > 0 的；负值标注“影响很小” |
| 30 组样本标注主观 | 评估不硬 | 两人独立标注；报告写局限 |
| 时间不够 | v3 做不完 | 先上 v2 安全基线；v3 作为加分项 |
| 老师问“创新点” | 答辩压力 | 讲“组合创新 + 可解释 + 可行动”，不吹“首创” |

---

## 13. 实施计划（Windows，6 天）

| 阶段 | 任务 | 产出 | 预计 |
| --- | --- | --- | --- |
| D0 | v2 修复：置信度、密码、项目质量 | 222 测试仍绿 | 0.5 天 |
| D1 | 图表：2 张表、别名、20–30 条关系 | `skill_aliases` / `skill_relations` | 0.5 天 |
| D2 | PPR + GraphSkillScorer | `PersonalizedPageRank`、`GraphSkillScorer` | 1 天 |
| D3 | 硬约束 + 置信度 + 解释 JSON | `GraphMatchEngine` | 1 天 |
| D4 | Dijkstra 学习路径 + 反事实 | `LearningPathFinder`、`CounterfactualAnalyzer` | 1 天 |
| D5 | 30 组评估 + 消融 + 报告数字 | `Ev03EvaluationTest`、`eval-report-v3.md` | 1 天 |
| D6 | 回归 + 演示 + 截图 | 全绿、截图、演示脚本 | 0.5 天 |

> 如果 D5 评估不理想，保留 v2 作为默认，v3 作为“实验性增强”在报告中展示，不影响主流程。

---

## 14. 创新点与报告写法

### 14.1 可以写的创新点

1. **技能图谱**：把技能、岗位、资源、先修关系建成图，解决“字面不匹配”问题；
2. **个性化 PageRank**：用图传播衡量技能亲和度，而不是只做精确匹配；
3. **最小成本学习路径**：用 Dijkstra 求“先学什么、再学什么”，而不是固定 4 步；
4. **反事实解释**：回答“补哪个技能最划算、分数涨多少”；
5. **可解释 + 可行动 + 可降级**：图不可用回退 v2，保证演示稳定。

### 14.2 不要写的话

- 不写“首创”；
- 不写“行业领先”；
- 不写“算法显著优于基线”（除非评估真的显示）；
- 不写“真实招聘效果”；
- 不写“AI 智能推荐”（大模型不参与打分）；
- 不写“总覆盖率 ≥80%”（UI 0%）。

### 14.3 报告可以这样表述

> 本项目面向课程规模的小样本场景，提出并实现了一种图增强可解释人岗匹配方法 GraphSkill Match。该方法参考 ESCO/O*NET 的技能分类思想、知识图谱推荐和个性化 PageRank，将技能先修关系、岗位技能要求和学习资源建成技能图谱，在精确覆盖率之外引入图谱亲和度和缺口惩罚，并通过 Dijkstra 生成最小成本学习路径、通过反事实分析给出可行动建议。该方法不依赖真实行为数据和大模型打分，在小样本、可解释、可降级方面适合课程演示。实验基于 30 组标注样本，与关键词基线、等权覆盖率基线和 v1/v2 版本对比，验证了 Top-1 稳定性和解释可复现性；但不宣称真实招聘效果或学术首创。

---

## 15. 参考链接

- ESCO：https://esco.ec.europa.eu/
- O*NET：https://www.onetcenter.org/
- JGraphT：https://jgrapht.org/
- RecBole：https://recbole.io/
- LightFM：https://making.lyst.com/lightfm/
- KGCN 论文：https://arxiv.org/abs/1904.12575
- KGAT 论文：https://arxiv.org/abs/1905.07854
- Personalized PageRank：Page et al., 1999
- 反事实解释：Wachter et al., 2017
- 可解释推荐综述：Zhang & Chen, 2018

> 这些链接用于报告“参考文献/开源参考”，不要大段复制；引用要规范。

---

## 16. 附录：一个完整例子（张三 → J01）

### 16.1 输入

学生：

```text
Java 4, MySQL 4, Spring Boot 3, Redis 2, Git 3, Linux 2, RabbitMQ 1
项目：校园二手交易平台（Java/Spring Boot/MySQL/Redis）、在线选课系统（Java/MySQL）
实习：星图科技 Java 后端开发实习生
偏好：后端开发、东莞、5000–7000、BOTH、ONSITE
```

岗位 J01：

```text
必需：Java(3, w=3)、MySQL(3, w=2)、Spring Boot(2, w=2)、Redis(3, w=1.5)
加分：Git(2, w=1)、Linux(3, w=1)、RabbitMQ(2, w=1)
```

### 16.2 精确覆盖

```text
Java: min(4/3,1)=1.0
MySQL: min(4/3,1)=1.0
Spring Boot: min(3/2,1)=1.0
Redis: min(2/3,1)=0.667
requiredCoverage = (3×1 + 2×1 + 2×1 + 1.5×0.667) / 8.5 = 0.941
preferredCoverage = (1×1 + 1×0.667 + 1×0.5) / 3 = 0.722
exactCoverage = 0.75×0.941 + 0.25×0.722 = 0.886
```

### 16.3 图谱覆盖

假设 PPR 归一化后：

```text
aff(Java)=1.0, aff(MySQL)=0.95, aff(Spring Boot)=0.9,
aff(Redis)=0.8, aff(Git)=0.85, aff(Linux)=0.75, aff(RabbitMQ)=0.7
```

```text
graphRequiredCoverage = (3×1 + 2×0.95 + 2×0.9 + 1.5×0.8) / 8.5 = 0.929
graphPreferredCoverage = (1×0.85 + 1×0.75 + 1×0.7) / 3 = 0.767
graphCoverage = 0.75×0.929 + 0.25×0.767 = 0.889
```

### 16.4 技能分

```text
skillScore = 45 × (0.7×0.886 + 0.3×0.889) - 5×(1-0.941)
          = 45 × (0.620 + 0.267) - 0.294
          = 45 × 0.887 - 0.295
          = 39.9 - 0.3
          = 39.6
```

其他维度：

```text
preferenceScore = 19.0
backgroundScore = 15.0
experienceScore = 10.0
potentialScore = 7.4
```

总分：

```text
totalScore = 39.6 + 19.0 + 15.0 + 10.0 + 7.4 = 91.0
```

> 实际实现后以测试结果为准；如果与 v1 的 91.3 有 0.1–0.3 差异，属于图谱/惩罚的正常影响，报告写清楚即可。

### 16.5 反事实

```text
当前 RabbitMQ level=1，岗位要求 2：
  提升到 3 级 → 重算总分 93.8 → delta +2.8
当前 Redis level=2，岗位要求 3：
  提升到 3 级 → 重算总分 92.1 → delta +1.1
当前 Linux level=2，岗位要求 3：
  提升到 3 级 → 重算总分 91.9 → delta +0.9
```

展示：

```text
最划算的补齐顺序：RabbitMQ（+2.8）> Redis（+1.1）> Linux（+0.9）。
```

### 16.6 学习路径

```text
1. RabbitMQ：消息队列入门，8h；
2. Redis：Redis 核心概念与实践，8h；
3. Linux：Linux 基础命令与 Shell，8h；
4. Spring Boot：Spring Boot 入门实战，24h（巩固）。
```

---

## 17. 结语

GraphSkill Match 不是“推翻重写”，而是把 v1/v2 的**可解释打分器**升级为**图增强的、可行动的推荐系统**：

- 对学生：知道“我适合什么、缺什么、先学什么、补了能涨多少”；
- 对老师：看到能力分布、岗位需求、学生差距；
- 对答辩：有算法、有图、有路径、有反事实、有评估；
- 对项目：保留 v2 降级，不会因为创新功能翻车。

如果时间只够做一件事：**先做 v2 置信度修正，保证演示稳定；再做 v3 的图谱 + 反事实，作为创新亮点。**

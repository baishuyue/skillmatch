# SkillMatch LTR：企业级参考架构与课程级落地（v4.0）

| 项目 | 内容 |
| --- | --- |
| 文档定位 | **企业级推荐算法参考架构 + 课程级可落地实现**；不是玩具打分器，也不是虚假的“生产系统” |
| 适用代码 | `com.dgut.skillmatch.recommendation` / `feature` / `training` / `serving` / `rerank` / `explain` |
| 前置版本 | v1.0 规则打分、v2.0 置信度修正、v3.0 图谱特征 |
| 目标版本 | v4.0：多路召回 + 学习排序（LTR）+ 校准 + MMR 重排 + 可解释 + 服务化 |
| 数据现实 | 没有真实学生投递/点击数据；用**合成数据**训练和评估，报告中必须明确写“模拟数据” |
| 创新定位 | 课程项目级“企业参考架构 + 学习排序落地”；**不宣称学术首创、不宣称生产级效果** |

---

## 0. 先把“企业级”说清楚

企业级推荐系统不是“一个更复杂的公式”，而是一条链路：

```text
数据 → 特征 → 召回 → 排序 → 重排 → 校准 → 解释 → 服务 → 监控 → 反馈
```

企业级算法通常包含：

1. **多路召回**：技能、类别、内容、图谱、热门、新鲜度；
2. **学习排序（LTR）**：从数据学习权重，而不是手工拍权重；
3. **校准**：分数能解释为概率/置信度；
4. **重排**：多样性、新颖性、业务约束、公平性；
5. **可解释**：特征归因、反事实、学习路径；
6. **服务化**：离线训练、模型版本、在线推理、缓存、降级、监控；
7. **反馈闭环**：曝光、点击、收藏、申请、转化；
8. **评估体系**：离线指标、在线 A/B、公平性、稳定性。

但必须诚实：

> 以 4 名演示学生、10 个岗位的数据量，**无法训练出一个真实企业级模型**。  
> 课程项目能做的，是**实现一条企业级参考链路的垂直切片**，用合成数据验证算法，用规则模型兜底，并在报告中明确数据局限。

这不是“玩具”，而是“企业级架构的课程级复现”。如果报告里把它包装成“真实招聘推荐系统”，那是虚假宣传；如果写成“企业参考架构 + 合成数据验证”，则是合格甚至优秀的课程项目。

---

## 1. v3 为什么还不够

v3 的图谱 + PPR + Dijkstra + 反事实已经比 v1 强，但它仍然是：

- **手工权重**：`0.7 × exact + 0.3 × graph`、`5 × gap` 都是拍脑袋；
- **没有训练/评估闭环**：无法证明权重最优；
- **没有候选召回**：只对全部已发布岗位打分，岗位多了会慢；
- **没有校准**：分数不是概率，无法做阈值/置信度决策；
- **没有重排**：Top-N 可能全是同类岗位，缺乏多样性；
- **没有服务化**：模型/规则耦合在代码里，无法版本化、灰度、回滚；
- **没有反馈**：不能从学生行为中学习。

v4 要补上这些。

---

## 2. v4 总体架构

```text
┌────────────────────────────────────────────────────────────────────┐
│ 0. 数据与特征层                                                    │
│ students / skills / projects / experiences / preferences          │
│ jobs / job_skills / learning_resources / skill_graph             │
│ events: impression / click / favorite / apply / recommend        │
│ FeatureStore: 学生特征、岗位特征、交叉特征、图谱特征、文本特征  │
└───────────────────────────────┬────────────────────────────────────┘
                                │
┌───────────────────────────────▼────────────────────────────────────┐
│ 1. 多路召回（Candidate Generation）                                │
│ ① 技能匹配 ② 类别匹配 ③ 图谱 PPR ④ 内容相似                     │
│ ⑤ 热门岗位 ⑥ 新鲜岗位 ⑦ 协同信号（如有）                        │
│ union → dedupe → cap 100                                          │
└───────────────────────────────┬────────────────────────────────────┘
                                │
┌───────────────────────────────▼────────────────────────────────────┐
│ 2. 排序（LTR）                                                     │
│ 特征向量 x(u,j) → 模型 s(u,j) → 校准 P(relevant|u,j)             │
│ 模型：Pairwise Logistic Regression（可解释） / GBDT（可选）       │
└───────────────────────────────┬────────────────────────────────────┘
                                │
┌───────────────────────────────▼────────────────────────────────────┐
│ 3. 重排（Re-ranking）                                              │
│ MMR 多样性 + 硬约束 + 公平性 + 业务规则                           │
└───────────────────────────────┬────────────────────────────────────┘
                                │
┌───────────────────────────────▼────────────────────────────────────┐
│ 4. 解释层                                                          │
│ 特征归因 + 反事实 + 图谱路径 + 学习路径 + LLM 文案（可选）        │
└───────────────────────────────┬────────────────────────────────────┘
                                │
┌───────────────────────────────▼────────────────────────────────────┐
│ 5. 服务层                                                          │
│ 离线训练 → 模型文件 → Java 推理 → 缓存 → 降级 v3/v2 → 监控       │
└───────────────────────────────┬────────────────────────────────────┘
                                │
┌───────────────────────────────▼────────────────────────────────────┐
│ 6. 评估与反馈                                                      │
│ 离线：P@K/MRR/nDCG/AUC/ECE；在线：A/B；公平性；稳定性；漂移       │
└────────────────────────────────────────────────────────────────────┘
```

---

## 3. 问题定义

给定：

- 学生 `u`：技能、项目、实习、证书、偏好、专业、学历、毕业年份；
- 岗位 `j`：类别、城市、薪资、学历、专业、技能要求、描述；
- 上下文 `c`：时间、渠道（课程 Demo 可忽略）。

学习一个排序函数：

```text
s(u,j) = f(x(u,j))
```

使得对于学生 `u`，更相关的岗位排在前面。

相关度标签：

| 标签 | 含义 | 说明 |
| ---: | --- | --- |
| 3 | 强相关 | 方向、技能、城市/类型基本匹配，核心技能差距小 |
| 2 | 部分相关 | 方向匹配但技能有明显缺口，或技能匹配但城市/类型不符 |
| 1 | 弱相关 | 有少量相关技能，但方向/背景不匹配 |
| 0 | 不相关 | 方向不匹配，核心技能完全缺失 |

---

## 4. 数据与特征

### 4.1 数据源

| 数据 | 来源 | 用途 |
| --- | --- | --- |
| 学生画像 | `students` / `student_skills` / `student_projects` / `student_experiences` / `student_certificates` / `career_preferences` | 学生特征 |
| 岗位 | `jobs` / `job_skills` / `job_majors` / `job_categories` | 岗位特征 |
| 技能图谱 | `skills` / `skill_aliases` / `skill_relations` | 图谱特征 |
| 学习资源 | `learning_resources` | 学习路径、资源时长 |
| 行为事件 | `job_interests` / `recommendation_runs` / `match_results` | 热门度、反馈（有限） |
| 合成数据 | `SyntheticDataGenerator` | 训练/评估 |

### 4.2 特征 schema（35 维）

#### A. 技能匹配（10）

| # | 特征 | 范围 | 说明 |
| ---: | --- | --- | --- |
| 1 | `required_coverage` | 0–1 | 必需技能加权覆盖率 |
| 2 | `preferred_coverage` | 0–1 | 加分技能加权覆盖率 |
| 3 | `weighted_coverage` | 0–1 | 0.75/0.25 加权 |
| 4 | `graph_affinity` | 0–1 | PPR 图谱亲和度 |
| 5 | `graph_coverage` | 0–1 | 图谱覆盖率 |
| 6 | `core_gap_count` | 0–1 | 核心技能缺口数归一化 |
| 7 | `gap_count` | 0–1 | 差距技能数归一化 |
| 8 | `skill_gap_ratio` | 0–1 | gap / required |
| 9 | `graph_distance` | 0–1 | 到目标技能的最短距离归一化 |
| 10 | `skill_match_count` | 0–1 | 命中技能数归一化 |

#### B. 求职意向（5）

| # | 特征 | 范围 | 说明 |
| ---: | --- | --- | --- |
| 11 | `category_match` | 0/1 | 类别一致 |
| 12 | `city_match` | 0/1 | 城市一致 |
| 13 | `salary_overlap` | 0/0.5/1 | 薪资重叠 |
| 14 | `employment_match` | 0/0.5/1 | 用工类型 |
| 15 | `remote_match` | 0/0.5/1 | 办公方式 |

#### C. 背景匹配（4）

| # | 特征 | 范围 | 说明 |
| ---: | --- | --- | --- |
| 16 | `major_match` | 0/0.5/1 | 专业匹配 |
| 17 | `education_meet` | 0/1 | 学历满足 |
| 18 | `graduation_match` | 0/0.5/1 | 毕业年份 |
| 19 | `major_category_match` | 0/1 | 专业大类匹配 |

#### D. 经历匹配（5）

| # | 特征 | 范围 | 说明 |
| ---: | --- | --- | --- |
| 20 | `related_project_count` | 0–1 | 相关项目数归一化 |
| 21 | `related_internship_count` | 0–1 | 相关实习数归一化 |
| 22 | `project_quality` | 0–1 | 项目质量 |
| 23 | `experience_diversity` | 0–1 | 项目/实习多样性 |
| 24 | `certificate_count` | 0–1 | 证书数归一化 |

#### E. 成长潜力（4）

| # | 特征 | 范围 | 说明 |
| ---: | --- | --- | --- |
| 25 | `skill_breadth` | 0–1 | 技能广度 |
| 26 | `avg_skill_level` | 0–1 | 平均等级 |
| 27 | `profile_completeness` | 0–1 | 画像完整度 |
| 28 | `preference_completeness` | 0–1 | 偏好完整度 |

#### F. 文本与行为（5）

| # | 特征 | 范围 | 说明 |
| ---: | --- | --- | --- |
| 29 | `text_similarity` | 0–1 | TF-IDF 余弦相似度 |
| 30 | `job_popularity` | 0–1 | 收藏/申请热度 |
| 31 | `job_freshness` | 0–1 | 发布时间新鲜度 |
| 32 | `job_required_count` | 0–1 | 必需技能数归一化 |
| 33 | `job_preferred_count` | 0–1 | 加分技能数归一化 |

#### G. 学生画像规模（2）

| # | 特征 | 范围 | 说明 |
| ---: | --- | --- | --- |
| 34 | `student_skill_count` | 0–1 | 技能数归一化 |
| 35 | `student_experience_count` | 0–1 | 项目+实习数归一化 |

### 4.3 特征处理

- 数值特征：归一化到 [0,1]；
- 缺失值：用 0 或均值填充，并加 `missing_flag`（可选）；
- 类别特征：类别/城市/用工/办公做 one-hot 或 target encoding；课程项目可先用匹配度数值；
- 文本特征：TF-IDF，分词用空格/标点，中文可按字/词；课程项目可先用技能词袋；
- 特征版本：`feature_version = "4.0"`，写进模型文件。

---

## 5. 多路召回

### 5.1 召回通道

| 通道 | 规则 | 召回数 |
| --- | --- | ---: |
| 技能匹配 | 岗位必需技能与学生技能有交集 | 30 |
| 类别匹配 | 岗位类别 = 学生偏好类别 | 20 |
| 图谱 PPR | 岗位技能图谱亲和度 Top-K | 20 |
| 内容相似 | TF-IDF 余弦 Top-K | 20 |
| 热门岗位 | 收藏/申请最多 | 10 |
| 新鲜岗位 | 最近 7 天发布 | 10 |
| 协同信号 | 相似学生收藏/申请（如有） | 10 |

### 5.2 合并

```text
candidates = union(channels)
candidates = dedupe(candidates)
candidates = cap(candidates, 100)
if candidates.size < 10: add all published jobs
```

### 5.3 召回评估

- Recall@K：相关岗位是否被召回；
- 各通道贡献占比；
- 召回延迟；
- 召回覆盖率。

---

## 6. 学习排序（LTR）

### 6.1 为什么用 LTR

- 规则模型：权重手工拍，无法证明最优；
- LTR：从标注数据学习“什么特征更重要”；
- 可解释：线性 LTR 的权重直接可读；
- 可评估：pairwise accuracy、AUC、nDCG；
- 可服务：模型文件可版本化、可回滚、可 A/B。

### 6.2 模型选择

| 模型 | 优点 | 缺点 | 建议 |
| --- | --- | --- | --- |
| Pairwise Logistic Regression | 简单、可解释、纯 Java、训练快 | 表达能力有限 | **主模型** |
| GBDT（Smile/Tribuo） | 非线性、特征交互、行业常用 | 依赖库、解释复杂 | 可选增强 |
| 两塔神经网络 | 召回强、可扩展 | 需训练数据/框架 | 不建议课程做 |
| 协同过滤 | 个性化强 | 冷启动、无行为数据 | 不做 |

### 6.3 Pairwise Logistic Regression

#### 6.3.1 训练样本

对每个学生 `u`，取相关岗位对 `(j_i, j_k)`，满足 `y_i > y_k`：

```text
d = x(u,j_i) - x(u,j_k)
label = 1
```

#### 6.3.2 模型

```text
P(j_i > j_k | u) = σ(w · d)
```

损失：

```text
L = -log σ(w · d) + λ/2 ||w||²
```

梯度：

```text
∂L/∂w = -(1 - σ(w · d)) d + λ w
```

训练：

- SGD / Adam；
- 学习率 0.01；
- L2 0.001；
- epoch 100；
- 早停：验证集 pairwise accuracy 不再提升。

#### 6.3.3 推理

对每个岗位 `j`：

```text
s(u,j) = w · x(u,j)
```

按 `s` 降序。

#### 6.3.4 校准

Platt scaling：

```text
P(relevant | u,j) = 1 / (1 + exp(-(A × s + B)))
```

在验证集上拟合 `A, B`，使预测概率与实际相关率一致。

#### 6.3.5 特征重要性

线性模型：

```text
importance_i = |w_i| × std(x_i)
```

归一化后展示 Top 10 特征。

### 6.4 可选 GBDT

如果时间允许，用 Smile `GradientBoosting` 或 Tribuo 训练 pointwise 模型：

- 输入：35 维特征；
- 输出：相关度 0–3；
- 损失：平方误差 / 交叉熵；
- 评估：AUC、nDCG、P@K；
- 解释：feature gain / SHAP 近似。

> 不建议为了“看起来高级”强行上 GBDT；如果线性模型已经能打，优先保证可解释和稳定。

---

## 7. 重排（Re-ranking）

### 7.1 MMR 多样性

```text
MMR = argmax_{j ∈ candidates} [ λ × relevance(j) - (1-λ) × max_{k ∈ selected} sim(j,k) ]
```

- `λ = 0.7`；
- `sim(j,k)`：类别、城市、技能集合的 Jaccard/Cosine；
- 目标：Top-N 不全是同一类岗位。

### 7.2 硬约束

| 约束 | 处理 |
| --- | --- |
| 必需技能覆盖率 < 0.3 | 降权/过滤 |
| 学历不满足 | 降权/过滤 |
| 核心技能缺失（weight ≥ 2.5 且 level 0） | 降权 |
| 岗位已归档/下架 | 过滤 |
| 学生画像为空 | 不生成推荐 |

### 7.3 公平性

- 不使用性别、年龄、民族、籍贯、院校背景；
- 测试：修改姓名/学号等字段，排序不变；
- 如未来有敏感属性，做 demographic parity 检查；
- 报告写明“算法不使用敏感特征，但不能保证社会层面完全公平”。

### 7.4 业务规则

- 新鲜岗位加成（可选）；
- 热门岗位加成（可选）；
- 课程 Demo 不做广告/付费排序。

---

## 8. 解释层

### 8.1 特征归因

对线性 LTR：

```text
contribution_i = w_i × x_i
```

展示 Top 5 正向/负向特征：

```text
为什么推荐 J01：
+ 技能匹配 0.92（权重 0.28）
+ 图谱亲和 0.88（权重 0.12）
+ 类别匹配 1.00（权重 0.10）
- 缺口数量 0.40（权重 -0.08）
```

### 8.2 反事实

对每个差距技能 `g`：

```text
x' = x with level(g) = 3
s' = w · x'
delta = s' - s
```

展示：

```text
如果把 RabbitMQ 补到 3 级，排序分预计 +0.18，排名从第 3 升到第 2。
```

### 8.3 图谱路径

- PPR 路径：学生技能 → 相关技能 → 岗位技能；
- 学习路径：Dijkstra 最短路径；
- 展示“为什么认为你适合/不适合”。

### 8.4 LLM 文案（可选）

- 输入：结构化解释 JSON；
- 输出：自然语言；
- 失败降级本地模板；
- 不参与打分/排名。

---

## 9. 服务化

### 9.1 离线训练

```text
合成数据 → 特征提取 → Pairwise LR 训练 → 验证/校准 → model/ltr-model.json
```

模型文件：

```json
{
  "modelVersion": "4.0",
  "featureVersion": "4.0",
  "featureNames": ["required_coverage", "..."],
  "weights": [0.28, 0.12, "..."],
  "bias": 0.03,
  "calibration": {"A": 1.2, "B": -0.4},
  "trainedAt": "2026-12-15T10:00:00",
  "metrics": {"pairwiseAccuracy": 0.82, "auc": 0.88}
}
```

### 9.2 在线推理

```text
request(studentId) →
  load student features →
  candidate generation →
  feature extraction →
  LTR score →
  calibration →
  MMR re-rank →
  explanation →
  response
```

### 9.3 缓存

- 学生特征：按 studentId 缓存，画像更新时失效；
- 岗位特征：启动时加载，岗位变更时失效；
- 图谱 PPR：按 studentId 缓存，画像更新时失效；
- 推荐结果：短时间缓存，避免重复计算。

### 9.4 降级

```text
if model file missing/invalid:
    use v3 GraphMatchEngine
if graph missing:
    use v2 MatchEngine
if v2 fails:
    use v1 rules
```

### 9.5 监控

- 分数分布；
- P@K / MRR 离线复算；
- 特征均值/缺失率；
- 延迟；
- 模型版本；
- 漂移告警。

### 9.6 A/B 测试设计

- A：v2 规则；
- B：v4 LTR；
- 指标：点击率、收藏率、申请率、推荐多样性；
- 课程 Demo 只做设计，不真实分流。

---

## 10. 合成数据

### 10.1 为什么需要合成数据

- 没有真实学生投递/点击数据；
- 4 名学生 × 10 个岗位不足以训练；
- 合成数据可以验证“模型能否恢复已知规律”；
- 报告必须写“合成数据，不是真实招聘数据”。

### 10.2 生成方法

1. 生成 200 名合成学生：
   - 技能：从 70 个技能中采样 3–12 个，等级 1–5；
   - 项目：0–3 个，技术栈从技能中采样；
   - 实习：0–2 个；
   - 偏好：类别、城市、薪资、用工、远程；
   - 专业/学历/毕业年份。
2. 生成 50 个合成岗位：
   - 类别、城市、薪资、学历、专业；
   - 必需/加分技能 2–8 个，等级 1–4，权重 1–3。
3. 生成 10,000 个学生-岗位对：
   - 用已知偏好函数计算相关度；
   - 加噪声；
   - 分箱为 0/1/2/3。
4. 划分：80% 训练、10% 验证、10% 测试。

### 10.3 已知偏好函数（Ground Truth）

```text
y* =
    0.30 × requiredCoverage
  + 0.15 × graphAffinity
  + 0.15 × preferenceMatch
  + 0.10 × backgroundMatch
  + 0.10 × experienceMatch
  + 0.10 × potential
  + 0.10 × textSimilarity
  + noise(0, 0.05)
```

分箱：

```text
y = 3 if y* >= 0.75
y = 2 if y* >= 0.55
y = 1 if y* >= 0.35
y = 0 otherwise
```

### 10.4 防止数据泄漏

- 训练/验证/测试按学生划分，不按 pair 随机划分；
- 同一学生不能同时出现在训练和测试；
- 特征只使用画像和岗位，不使用标签；
- 合成数据的 ground truth 权重不能直接写进特征。

---

## 11. 评估

### 11.1 离线指标

| 指标 | 说明 |
| --- | --- |
| Pairwise Accuracy | 正确排序的岗位对比例 |
| AUC | 相关/不相关二分类 |
| Precision@3 | 前 3 个推荐中相关比例 |
| Precision@5 | 前 5 个推荐中相关比例 |
| MRR | 第一个相关岗位排名倒数 |
| nDCG@5 | 分级相关性的排序质量 |
| ECE | 校准误差 |
| Diversity@5 | Top-5 类别/技能多样性 |

### 11.2 基线

1. 关键词匹配；
2. 等权覆盖率；
3. v1 规则；
4. v3 图谱；
5. v4 Pairwise LR；
6. v4 GBDT（可选）。

### 11.3 消融

| 变体 | 说明 |
| --- | --- |
| v4-full | 完整 |
| v4-no-graph | 去掉图谱特征 |
| v4-no-text | 去掉文本相似 |
| v4-no-popularity | 去掉热门/新鲜 |
| v4-no-mmr | 去掉多样性重排 |

### 11.4 公平性

- 输入不含敏感特征；
- 修改姓名/学号，排序不变；
- 如有可能，检查不同专业/性别的推荐差异（合成数据）；
- 报告写明局限。

### 11.5 解释忠实度

- 特征归因与分数一致；
- 反事实 delta 可复现；
- 学习路径可执行；
- 人工评分 1–5，目标 ≥ 4。

---

## 12. Java 实现

### 12.1 包结构

```text
com.dgut.skillmatch.feature
├── FeatureVector
├── FeatureSchema
├── FeatureExtractor
└── FeatureNormalizer

com.dgut.skillmatch.training
├── PairwiseLogisticRegression
├── ModelTrainer
├── ModelEvaluator
├── SyntheticDataGenerator
└── Calibration

com.dgut.skillmatch.serving
├── LtrScorer
├── ModelRepository
├── CandidateGenerator
├── FeatureCache
└── RecommendService

com.dgut.skillmatch.rerank
├── MmrReranker
├── HardConstraints
└── FairnessFilter

com.dgut.skillmatch.explain
├── FeatureAttribution
├── CounterfactualAnalyzer
└── LearningPathExplainer

com.dgut.skillmatch.graph
├── SkillGraph
├── PersonalizedPageRank
└── LearningPathFinder
```

### 12.2 核心 Java 类

```java
public final class FeatureVector {
    private final double[] values;
    private final String[] names;
    // get/set/dot
}

public final class FeatureExtractor {
    public FeatureVector extract(StudentProfile profile, JobRequirement job) {
        // 35 features
    }
}

public final class PairwiseLogisticRegression {
    private double[] weights;
    private double bias;

    public void train(List<PairSample> samples, int epochs, double lr, double l2) { ... }
    public double score(FeatureVector x) { return dot(weights, x) + bias; }
    public ModelMetrics evaluate(List<PairSample> test) { ... }
}

public final class CandidateGenerator {
    public List<Job> recall(StudentProfile profile, List<Job> published) { ... }
}

public final class MmrReranker {
    public List<ScoredJob> rerank(List<ScoredJob> scored, double lambda, int topN) { ... }
}

public final class LtrScorer {
    public ScoredJob score(StudentProfile p, JobRequirement j) { ... }
}
```

### 12.3 训练命令

```bash
# 生成合成数据
java -cp target/classes com.dgut.skillmatch.training.SyntheticDataGenerator \
  --students 200 --jobs 50 --pairs 10000 --out data/synthetic

# 训练
java -cp target/classes com.dgut.skillmatch.training.ModelTrainer \
  --train data/synthetic/train.csv \
  --valid data/synthetic/valid.csv \
  --test data/synthetic/test.csv \
  --model model/ltr-model.json
```

### 12.4 依赖

- 纯 Java：Pairwise Logistic Regression 自己实现；
- 可选：Smile（GBDT）、Tribuo（GBDT）、DJL（神经网络）；
- 不建议课程项目上 Spark/Flink/Kafka；
- 如果要“企业感”，报告画架构图即可，代码保持轻量。

---

## 13. 与 v3 的关系

| 层 | v3 | v4 |
| --- | --- | --- |
| 召回 | 全量岗位 | 多路召回 |
| 特征 | 手工 5 维 | 35 维特征 |
| 排序 | 手工权重 | LTR 学习 |
| 校准 | 无 | Platt scaling |
| 重排 | 无 | MMR + 硬约束 |
| 解释 | 模板 + 反事实 | 特征归因 + 反事实 + 路径 |
| 服务 | 代码内 | 模型文件 + 缓存 + 降级 |
| 评估 | 30 组 | 合成 10k + 30 组真实标注 |

v3 的图谱/PPR/Dijkstra **保留**，作为 v4 的特征和解释组件。

---

## 14. 实施计划（Windows，6 天）

| 阶段 | 任务 | 产出 |
| --- | --- | --- |
| D0 | v2 修复：置信度、密码、项目质量 | 222 测试全绿 |
| D1 | 特征 schema + 合成数据生成器 | `FeatureExtractor`、`SyntheticDataGenerator` |
| D2 | Pairwise LR 训练 + 评估 | `ModelTrainer`、`ModelEvaluator`、`ltr-model.json` |
| D3 | 召回 + 推理 + 校准 + MMR | `CandidateGenerator`、`LtrScorer`、`MmrReranker` |
| D4 | 解释：归因 + 反事实 + 学习路径 | `FeatureAttribution`、`CounterfactualAnalyzer` |
| D5 | 评估 + 消融 + 报告数字 | `eval-report-v4.md` |
| D6 | 演示 + 截图 + PPT | 5–8 分钟演示 |

> 如果 D5 评估不理想，默认仍用 v3/v2，v4 作为“实验性增强”展示。

---

## 15. 报告/PPT 怎么讲

### 15.1 可以讲

- 企业级推荐链路：召回 → 排序 → 重排 → 校准 → 解释 → 服务；
- 35 维特征工程；
- Pairwise LTR 从数据学习权重；
- 合成数据 10k 训练/验证/测试；
- MMR 多样性；
- 特征归因 + 反事实；
- 降级 v3/v2；
- 评估指标和消融。

### 15.2 必须写清楚

- 数据是**合成数据**，不是真实招聘数据；
- 模型是**课程级实现**，不是生产系统；
- 不宣称真实招聘效果；
- 不宣称学术首创；
- 不宣称“企业级生产级”。

### 15.3 一句话定位

> 本项目实现了一条企业推荐系统的课程级垂直切片：多路召回、35 维特征、Pairwise LTR、校准、MMR 重排、特征归因与反事实解释，并用合成数据完成离线评估；同时保留 v3/v2 规则模型作为降级，保证演示稳定。

---

## 16. 风险与应对

| 风险 | 影响 | 应对 |
| --- | --- | --- |
| 合成数据不真实 | 评估结论有限 | 报告写明；用 30 组真实标注做补充 |
| 线性模型不够强 | 指标一般 | 可选 GBDT；但先保证可解释 |
| 训练/推理复杂 | 时间不够 | 先做 v4 最小闭环；v3/v2 兜底 |
| 特征泄漏 | 指标虚高 | 按学生划分；不用标签特征 |
| 模型文件不存在 | 启动失败 | 自动回退 v3/v2 |
| 解释不可信 | 答辩被问 | 归因 + 反事实 + 人工评分 |
| 过度包装 | 学术诚信风险 | 明确“合成数据/课程级/非生产” |

---

## 17. 参考链接

- YouTube DNN：https://static.googleusercontent.org/media/research.google.com/zh-CN//pubs/archive/45530.pdf
- Wide & Deep：https://arxiv.org/abs/1606.07792
- DLRM：https://arxiv.org/abs/1906.00091
- Two-Tower：https://ai.googleblog.com/2020/09/announcing-two-tower-recurrent-neural.html
- ESMM：https://arxiv.org/abs/1804.07931
- DIN：https://arxiv.org/abs/1706.06978
- MMoE：https://dl.acm.org/doi/10.1145/3219819.3220003
- FAISS：https://github.com/facebookresearch/faiss
- HNSW：https://arxiv.org/abs/1603.09320
- Feast：https://feast.dev/
- TensorFlow Serving：https://www.tensorflow.org/tfx/guide/serving
- ONNX Runtime：https://onnxruntime.ai/
- DJL：https://djl.ai/
- Tribuo：https://tribuo.org/
- Smile：https://haifengl.github.io/
- RecBole：https://recbole.io/
- LightGBM：https://github.com/microsoft/LightGBM
- XGBoost：https://github.com/dmlc/xgboost
- MMR：https://dl.acm.org/doi/10.1145/234828.234832
- SHAP：https://github.com/shap/shap
- 反事实解释：Wachter et al., 2017
- ESCO：https://esco.ec.europa.eu/
- O*NET：https://www.onetcenter.org/

> 报告引用要规范；不要大段复制。

---

## 18. 结语

如果 v3 是“图增强的规则推荐”，v4 就是“企业参考架构下的学习排序”：

- **召回**解决“从哪里找”；
- **LTR** 解决“哪个更重要”；
- **校准**解决“分数可信吗”；
- **MMR** 解决“推得是否单一”；
- **归因/反事实**解决“为什么推、怎么改进”；
- **服务化**解决“怎么上线、怎么降级”。

但请记住：

> 课程项目的价值不在于假装自己是生产系统，而在于**把企业链路中最重要的环节做出来、讲清楚、评估明白**。  
> 合成数据 + 30 组真实标注 + 可解释 + 可降级，就是课程条件下最有含金量的做法。

如果时间只够做一件事：**先做 v4 的 Pairwise LR + 35 维特征 + 离线评估；v3 图谱作为特征，v2 作为兜底。**  
这样报告里既有“企业级架构”，又有“可运行代码”，不会空对空。

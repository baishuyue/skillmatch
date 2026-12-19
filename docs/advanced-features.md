# SkillMatch 高级求职功能 Demo 设计（免费）：简历诊断 / 竞争力分析 / 岗位竞争度

| 项目 | 内容 |
| --- | --- |
| 文档定位 | 参考 BOSS 直聘等招聘平台常见付费功能形态，做**免费、原创的课程级 Demo**；不抓取、不复制对方数据和界面 |
| 目标 | 让项目从“推荐系统”升级为“求职决策工具”，增强商业价值和答辩亮点 |
| 数据原则 | 只用本地演示数据 + 合成同伴池；**不宣称真实招聘数据/真实竞争人数** |
| 隐私原则 | 简历先脱敏再分析；默认不存原文；发给大模型前必须脱敏并征得同意 |
| 与 v4 关系 | 独立增值模块；可把简历关键词覆盖、竞争力分作为 v4 的附加特征 |
| 优先级 | P1：简历诊断、竞争力分析、岗位竞争度；P2：简历导出、薪资洞察、岗位订阅 |

---

## 0. 为什么加这些功能

当前 SkillMatch 的核心是“画像 → 推荐 → 匹配详情 → 学习路径”。它解决了“我适合什么岗位”，但还没有解决：

1. **我的简历能不能过筛选？**（简历诊断）
2. **我和同专业/同方向的人比，处在什么位置？**（竞争力分析）
3. **这个岗位有多少人竞争？我排第几？**（岗位竞争度）
4. **我的简历怎么改才能更匹配？**（简历优化建议）

这些正是招聘平台常见付费功能的形态。做成**免费的课程 Demo**，可以：

- 增强项目亮点：从“推荐岗位”扩展到“诊断简历 → 评估竞争力 → 分析岗位竞争 → 优化路径”的求职决策闭环；
- 增加答辩亮点：不只是推荐，还有“诊断 → 竞争 → 优化”的闭环；
- 复用现有数据：技能、岗位、学生画像、推荐结果；
- 控制风险：本地规则 + 合成数据，不依赖真实招聘平台。

---

## 1. 功能总览

| 功能 | 用户问题 | 输入 | 输出 | 优先级 |
| --- | --- | --- | --- | --- |
| 简历诊断 | 我的简历写得怎么样？ | 简历文本 + 目标岗位 | 分数、雷达、缺失关键词、修改建议、改写示例 | P1 |
| 竞争力分析 | 我和同伴比怎么样？ | 学生画像 + 同伴筛选 | 百分位、雷达、优势/差距、建议 | P1 |
| 岗位竞争度 | 这个岗位卷不卷？ | 岗位 + 候选人池 | 竞争指数、匹配人数、覆盖率分布、你的排名 | P1 |
| 岗位洞察 | 这个岗位薪资/技能要求如何？ | 岗位 + 同类岗位 | 薪资对比、技能要求、城市/学历 | P1/P2 |
| 简历导出 | 能不能生成一份匹配简历？ | 画像 + 目标岗位 | Markdown/HTML/PDF | P2 |
| 岗位订阅 | 有新岗位提醒我 | 搜索条件 | 本地通知/列表 | P2 |

---

## 2. 简历诊断（Resume Analysis）

### 2.1 用户体验

```text
学生端 → 简历诊断
┌──────────────────────────────────────────────┐
│ 目标岗位：[J01 Java 后端开发实习生 ▼]         │
│ 简历文本：[粘贴简历，1000–3000 字]            │
│ [开始诊断]                                   │
│ 隐私提示：简历会先脱敏；不会保存原文          │
└──────────────────────────────────────────────┘

诊断结果：
- 总分 78/100（良好）
- 雷达：完整性 / 关键词 / 项目成果 / 表达 / 格式 / 岗位匹配
- 缺失关键词：RabbitMQ、Linux、Redis
- 问题：
  1. 项目描述缺少量化结果；
  2. 没有“实习”段落；
  3. 技能列表过散，和岗位要求不对应；
  4. 自我评价空泛。
- 改写示例：
  原句：“负责后端接口开发。”
  改后：“独立设计并实现 12 个 RESTful 接口，将订单查询响应时间从 800ms 降至 220ms。”
```

### 2.2 处理流程

```text
1. 输入校验：长度 100–5000 字；目标岗位存在；
2. PII 脱敏：手机号、邮箱、身份证、姓名、学号；
3. 结构识别：教育/项目/实习/技能/证书/自我评价；
4. 技能抽取：词典 + 别名 + 正则；
5. 关键词覆盖：岗位必需/加分技能；
6. 表达分析：动作动词、数字/百分比、STAR、长度；
7. 打分：六维加权；
8. 生成建议：最低 3 个维度 + 缺失关键词；
9. 生成改写示例：本地模板；可选 LLM；
10. 返回结果；可选保存脱敏快照。
```

### 2.3 PII 脱敏

| 类型 | 规则 | 替换 |
| --- | --- | --- |
| 手机号 | `1[3-9]\d{9}` | `[PHONE]` |
| 邮箱 | `[\w.+-]+@[\w-]+\.[\w.]+` | `[EMAIL]` |
| 身份证 | `\d{17}[\dXx]` | `[ID]` |
| 姓名 | 学生档案姓名 | `[NAME]` |
| 学号 | 学生档案学号 | `[STUDENT_NO]` |

要求：

- 脱敏后再进行 LLM 调用；
- 默认不保存原文，只保存哈希 + 脱敏文本；
- 用户可以删除诊断记录；
- 报告/截图中不出现真实个人信息。

### 2.4 评分公式

```text
resumeScore =
    20 × sectionCompleteness
  + 25 × keywordCoverage
  + 20 × evidenceQuality
  + 15 × expressionQuality
  + 10 × formatScore
  + 10 × jobFit
```

| 维度 | 分值 | 计算 |
| --- | ---: | --- |
| 结构完整性 | 20 | 识别到的段落 / 6（教育、项目、实习、技能、证书、自我评价） |
| 岗位关键词 | 25 | 命中的必需/加分技能数 / 总数；必需权重更高 |
| 项目/成果证据 | 20 | 有动作动词 + 数字/结果的项目比例；实习结果比例 |
| 表达质量 | 15 | 动作动词比例、句子长度、是否堆砌形容词 |
| 格式 | 10 | 长度 300–1500 字、分点、无大段文字 |
| 岗位匹配 | 10 | 现有推荐总分 / 100 |

说明：

- 这是**课程级启发式评分**，不是招聘平台真实算法；
- 报告中要写“基于规则和词典的演示评分，不保证真实筛选结果”；
- 如果接 LLM，LLM 只做改写建议，不直接决定分数。

### 2.5 关键词覆盖

```text
requiredHit = |requiredSkills ∩ resumeSkills| / |requiredSkills|
preferredHit = |preferredSkills ∩ resumeSkills| / |preferredSkills|
keywordCoverage = 0.7 × requiredHit + 0.3 × preferredHit
```

- 技能抽取使用 `skills` + `skill_aliases`；
- 支持中文别名（如“消息队列”→RabbitMQ）；
- 未命中关键词进入 `missingKeywords`。

### 2.6 项目/成果证据

对每个项目段落：

```text
hasAction = 包含动作动词（实现/设计/优化/搭建/推动/降低/提升/完成）
hasNumber = 包含数字/百分比/时长/规模
hasResult = 包含结果词（提升/降低/减少/提高/达到/缩短）
```

```text
evidenceQuality =
    0.6 × (完整项目数 / max(项目数,1))
  + 0.4 × (有结果的实习数 / max(实习数,1))
```

完整项目 = 有动作 + 有数字 + 有结果。

### 2.7 表达质量

```text
actionRatio = 动作动词句 / 总句数
lengthScore = 1 - |平均句长 - 25| / 25（截断到 0–1）
expressionQuality = 0.5 × actionRatio + 0.5 × lengthScore
```

### 2.8 格式分

| 条件 | 分数 |
| --- | ---: |
| 300–1500 字 | 1.0 |
| 1500–2500 字 | 0.7 |
| <300 或 >2500 | 0.4 |
| 有分点/段落 | +0.2（上限 1.0） |

### 2.9 建议生成

优先取最低的 3 个维度，生成 3–5 条建议：

- 未匹配的岗位关键词单独列出；只有确实用过，才建议补入对应经历。未识别不代表不会。
- 项目证据弱 → 摘录脱敏后的项目原句，询问实际分工和可核对的记录。有测量结果才填写数字；没有合适原句时只给提示。
- 结构缺失 → “补充实习/证书段落”；
- 表达弱 → “减少‘负责’‘参与’，改用‘实现/优化/设计’”；
- 格式问题 → “控制在一页，分 3–5 个项目，每段 2–4 行”。

### 2.10 LLM 改写（可选）

- 输入：脱敏后的项目句子 + 目标岗位技能；
- 输出：严格 JSON `{ "original": "...", "rewritten": "...", "reason": "..." }`；
- 校验：不含 PII、不超过长度、不含禁用词；
- 失败降级本地模板；
- 不让 LLM 打分。

### 2.11 数据表

```sql
CREATE TABLE resume_analyses (
  id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id             BIGINT UNSIGNED NOT NULL,
  student_id          BIGINT UNSIGNED NULL,
  job_id              BIGINT UNSIGNED NULL,
  resume_hash         VARCHAR(64) NOT NULL,
  resume_text_redacted TEXT NULL,
  score               DECIMAL(5,1) NOT NULL,
  missing_keywords    JSON NULL,
  suggestions         JSON NULL,
  created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_resume_user (user_id, created_at),
  CONSTRAINT fk_resume_user
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_resume_student
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE SET NULL,
  CONSTRAINT fk_resume_job
    FOREIGN KEY (job_id) REFERENCES jobs(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
```

- 默认不保存原文；
- `resume_hash` 用于去重/审计；
- `resume_text_redacted` 可选保存，用户可删除。

### 2.12 权限

| 角色 | 权限 |
| --- | --- |
| 学生 | 分析本人简历；查看本人历史；删除本人记录 |
| 老师 | 查看已授权学生的诊断结果（只读）；访问写审计 |
| 管理员 | 查看全部；测试功能 |

- 简历是敏感数据，老师/管理员访问必须写 `RESUME_ANALYSIS_ACCESS` 审计；
- 不在列表中展示简历原文，只展示分数/建议；
- 导出/截图不得包含真实个人信息。

---

## 3. 竞争力分析（Competitiveness Analysis）

### 3.1 用户体验

```text
学生端 → 竞争力分析
筛选：专业 [计算机科学与技术] 方向 [后端开发] 年级 [2024级]
结果：
- 综合竞争力 72/100，超过 68% 的模拟同伴
- 雷达：目标岗位覆盖 / 技能等级 / 项目质量 / 实习 / 证书 / 偏好匹配
- 优势：项目质量前 20%、技能广度前 35%
- 差距：实习经历低于同伴中位数、RabbitMQ 未掌握
- 建议：补一段后端实习；把 Redis 从 2 级提升到 3 级
- 样本：N=120（演示学生 + 合成同伴），仅供参考
```

### 3.2 同伴池

- 真实演示学生：4 名；
- 合成同伴：按专业/方向/年级生成 100–200 名；
- 只使用聚合统计，不展示个人姓名；
- 报告/页面标注“模拟同伴池”。

### 3.3 竞争力公式

每个维度归一化到 0–1：

```text
competitiveness =
    0.35 × targetJobCoverage
  + 0.20 × skillLevel
  + 0.15 × projectQuality
  + 0.15 × internship
  + 0.10 × certificate
  + 0.05 × preferenceMatch
```

| 维度 | 计算 |
| --- | --- |
| 目标岗位覆盖 | 对目标岗位的 requiredCoverage |
| 技能等级 | 平均等级 / 5 |
| 项目质量 | 完整项目数 / 3，封顶 1 |
| 实习 | 有实习 1，无 0 |
| 证书 | min(证书数, 2) / 2 |
| 偏好匹配 | 类别/城市/薪资/用工/远程匹配度 |

### 3.4 百分位

```text
percentile = count(peerScore < studentScore) / (N - 1) × 100
```

- N 为筛选后的模拟同伴数加本人。N < 10 时不报告百分位、相对优势/差距或由同伴比较得出的建议（不是 0 分，也不是没有差距）。个人六维、综合分以及岗位明确列出的必需技能仍可查看；未自评不等于不会。
- 至少 9 名对照者加本人，才按既有公式描述这组模拟同伴；不是实际求职人群排名或录取概率。
- 不展示“击败了某某”，避免人身比较；
- 展示“超过 X% 的模拟同伴”。

### 3.5 建议

- 取低于同伴中位数的维度，生成 3 条建议；
- 与目标岗位差距联动；
- 不做“你不行”的负向表达，用“提升空间”。

### 3.6 权限

- 学生本人；
- 老师查看已授权学生；
- 管理员全部；
- 访问写审计（可选）。

---

## 4. 岗位竞争度（Job Competition Analysis）

### 4.1 用户体验

在岗位详情页增加“竞争分析”标签：

```text
J01 Java 后端开发实习生
竞争指数：72/100（高）
- 匹配候选人：8/12（模拟）
- 平均必需技能覆盖率：64%
- 最高覆盖率：92%
- 你的覆盖率：88%，排名 2/12
- 热门技能：Java、MySQL、Spring Boot、Redis
- 薪资：4000–6000，低于同类岗位中位数 5500
- 建议：补 RabbitMQ、Linux；你的 Redis 已接近要求
```

### 4.2 候选人池

- 演示学生 + 合成同伴；
- 对每个候选人计算 `requiredCoverage`；
- 只使用聚合，不展示真实个人信息；
- 标注“模拟竞争度，基于演示/合成数据”。

### 4.3 竞争指数

```text
matchRate = 匹配候选人 / 候选人总数
avgCoverage = 平均 requiredCoverage
topCoverage = 最高 requiredCoverage
skillRarity = 1 - 平均(掌握该技能的候选人比例)
salaryAttractiveness = 岗位薪资中位数 / 同类岗位薪资中位数（截断 0–1.5 后归一化）

competitionIndex = 100 × (
    0.30 × matchRate
  + 0.25 × avgCoverage
  + 0.20 × topCoverage
  + 0.15 × skillRarity
  + 0.10 × salaryAttractiveness
)
```

| 指数 | 等级 |
| --- | --- |
| <40 | 低竞争 |
| 40–70 | 中等竞争 |
| >70 | 高竞争 |

### 4.4 你的排名

```text
yourCoverage = requiredCoverage(student, job)
rank = 1 + count(peerCoverage > yourCoverage)
```

- 展示“你的覆盖率 88%，排名 2/12（模拟）”；
- 不展示其他候选人姓名；
- 可展示匿名画像：“Top 1：Java 4、MySQL 4、Redis 3”。

### 4.5 岗位洞察

- 薪资 vs 同类岗位中位数；
- 必需技能数量/权重；
- 城市/学历/用工；
- 技能需求热度（按岗位出现次数）；
- 与同类岗位的差异。

### 4.6 权限

- 所有登录用户可看岗位竞争度；
- 不展示真实申请人；
- 数据不足时显示“样本不足”。

---

## 5. 简历导出（P2）

### 5.1 功能

- 根据学生画像 + 目标岗位，生成 Markdown/HTML 简历；
- 自动调整技能顺序、项目描述；
- 导出 `.md` / `.html`；
- PDF 可选（JavaFX WebView 打印或浏览器打印）。

### 5.2 模板

```markdown
# 张三
求职意向：Java 后端开发实习生

## 技能
- Java（4级）、MySQL（4级）、Spring Boot（3级）、Redis（2级）

## 项目
### 校园二手交易平台（后端开发）
- 实现 12 个 RESTful 接口，订单查询响应时间从 800ms 降至 220ms
- 使用 Redis 缓存热点数据，QPS 提升 3 倍

## 实习
### 星图科技 · Java 后端开发实习生
- 参与订单模块接口开发与缺陷修复
```

### 5.3 注意

- 导出前再次脱敏/确认；
- 不包含手机号/邮箱除非用户主动填写；
- 报告截图不展示真实联系方式。

---

## 6. 岗位订阅 / 提醒（P2）

- 保存筛选条件：类别、城市、薪资、用工、远程；
- 新岗位发布时匹配；
- 本地通知（JavaFX 系统托盘/页面红点）；
- 不做邮件/短信，避免隐私和配置复杂度。

---

## 7. 与 v4 推荐的集成

| 模块 | 集成点 |
| --- | --- |
| 简历诊断 | 产出 `resumeScore`、`keywordCoverage`，可作为 v4 的附加特征；用户确认后可将简历技能补入画像 |
| 竞争力分析 | 产出 `peerPercentile`，用于解释“你在同伴中的位置”；不参与排序，避免不公平 |
| 岗位竞争度 | 产出 `competitionIndex`，用于解释“这个岗位竞争程度”；可作为重排的业务约束（可选） |
| 简历导出 | 使用画像和岗位关键词，生成定制简历 |
| 岗位订阅 | 使用推荐/召回结果，做新岗位提醒 |

建议：

- **不要**把竞争力/竞争度直接加入排序主公式，避免“因为同伴强就压低你”的公平性问题；
- 作为**解释/建议/重排约束**使用；
- 简历诊断的关键词覆盖可以作为特征，但需要用户确认，不能偷偷改画像。

---

## 8. 技术实现

### 8.1 新增服务

```text
com.dgut.skillmatch.service
├── ResumeAnalysisService
├── CompetitivenessService
├── JobCompetitionService
├── JobInsightService
├── ResumeExportService
└── JobAlertService（P2）

com.dgut.skillmatch.resume
├── ResumeParser
├── PiiRedactor
├── ResumeScorer
├── ResumeSuggestionBuilder
└── ResumeRewriter（LLM 可选）

com.dgut.skillmatch.competition
├── PeerPool
├── CompetitivenessCalculator
├── JobCompetitionCalculator
└── PercentileCalculator
```

### 8.2 新增页面

```text
ui/
├── ResumeAnalysisPage.java
├── CompetitivenessPage.java
├── JobCompetitionPage.java（或 JobDetailPage 标签）
└── ResumeExportPage.java（P2）
```

### 8.3 导航

- 学生：新增“简历诊断”“竞争力分析”；
- 岗位详情：新增“竞争分析”标签；
- 老师：学生工作区可查看授权学生的诊断/竞争力（只读）；
- 管理员：全部只读。

### 8.4 权限与审计

- 简历诊断：`checkStudentAccess(..., GENERATE)`；老师/管理员访问写审计；
- 竞争力：`checkStudentAccess(..., READ)`；
- 岗位竞争度：`requireLogin`；
- 简历原文不进日志、不进 LLM、不进报告。

### 8.5 测试

| 测试类 | 用例 |
| --- | --- |
| `PiiRedactorTest` | 手机/邮箱/身份证/姓名/学号脱敏 |
| `ResumeParserTest` | 段落识别、技能抽取、别名 |
| `ResumeScorerTest` | 六维评分、边界、空简历 |
| `ResumeSuggestionBuilderTest` | 建议、缺失关键词、改写示例 |
| `CompetitivenessServiceTest` | 百分位、空同伴池、隐私 |
| `JobCompetitionServiceTest` | 竞争指数、无候选人、高/低竞争 |
| `ResumeExportServiceTest` | Markdown/HTML 生成、脱敏 |

---

## 9. 数据与合规

- 不抓取 BOSS 直聘/其他平台数据；
- 不复制对方 UI/文案；
- 不宣称“真实竞争人数/真实薪资”；
- 所有同伴/竞争数据标注“模拟”；
- 简历脱敏、最小化存储、可删除；
- 报告写“课程 Demo，参考招聘平台付费功能形态；本项目免费，不做收费”。

---

## 10. 商业价值写法

报告可以这样写：

> 这些能力在招聘平台上常作为付费服务；本项目做**免费课程 Demo**，不实现支付、订阅或真实数据接入。报告可以说明“参考了行业常见的高级功能形态”，但不要把本项目描述成付费产品。如果未来产品化，可再讨论 B 端授权或订阅模式；课程阶段只做免费功能演示。

注意：

- 不写“已和招聘平台合作”；
- 不写“真实企业数据”；
- 不写“保证 offer”。

---

## 11. 实施计划

| 阶段 | 任务 | 产出 | 预计 |
| --- | --- | --- | --- |
| D1 | 简历解析 + PII 脱敏 + 评分 | `ResumeAnalysisService` + 测试 | 1 天 |
| D2 | 简历诊断页面 + 建议/改写 | `ResumeAnalysisPage` | 0.5 天 |
| D3 | 竞争力计算 + 同伴池 + 页面 | `CompetitivenessService` / Page | 1 天 |
| D4 | 岗位竞争度 + 岗位详情标签 | `JobCompetitionService` / Page | 0.5 天 |
| D5 | 简历导出 / 岗位洞察（可选） | `ResumeExportService` / `JobInsightPage` | 0.5 天 |
| D6 | 截图 + 报告/PPT 素材 | 6–8 张截图 | 0.5 天 |

> 如果时间不够，优先做“简历诊断 + 竞争力分析 + 岗位竞争度”三件套；简历导出/岗位订阅放 P2。

---

## 12. 验收标准

- [ ] 简历诊断能识别 6 个段落、抽取技能、给出分数和 3–5 条建议；
- [ ] PII 脱敏测试全部通过；
- [ ] 竞争力分析显示百分位、雷达、优势/差距；
- [ ] 岗位竞争度显示指数、匹配人数、你的排名；
- [ ] 所有模拟数据标注“模拟”；
- [ ] 老师/管理员访问简历诊断写审计；
- [ ] 截图 6–8 张，无真实个人信息；
- [ ] 报告/PPT 有“高级求职功能 Demo（免费）”章节。

---

## 13. 风险与应对

| 风险 | 应对 |
| --- | --- |
| 简历评分不专业 | 明确“规则演示”，不宣称真实筛选 |
| 同伴池太小 | 合成 100–200 名，标注模拟 |
| 隐私风险 | 脱敏、最小化存储、可删除、审计 |
| 功能太多做不完 | 先做三件套，导出/订阅 P2 |
| 老师问“数据哪来的” | 明确本地演示/合成数据 |
| 与推荐算法耦合 | 独立 Service，不改变 v4 主排序 |

---

## 14. 结语

这三项功能的价值不只是“多几个页面”，而是把项目从：

> “推荐岗位”

升级为：

> “诊断简历 → 评估竞争力 → 分析岗位竞争 → 给出优化路径 → 再推荐”

这更接近真实求职决策闭环，也更有商业故事。课程阶段只做**形态 Demo + 模拟数据 + 可解释规则**，既不虚假宣传，也能在答辩中讲出完整逻辑。

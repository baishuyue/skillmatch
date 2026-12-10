# SkillMatch 代码审查与模拟验收报告

| 项目 | 内容 |
| --- | --- |
| 审查对象 | `https://github.com/baishuyue/skillmatch` |
| 审查提交 | `afbd6e4`（main，2026-12-10） |
| 审查日期 | 2026-12-10 |
| 审查方式 | clone 全量读码、`mvn package`、`mvn test`、`mvn verify` + JaCoCo、测试库 SQL 抽查、GUI 启动尝试（本机远程显示 GLX 受限，未能截图） |
| 结论 | **代码实现达到课程 Demo 的较高水平，但当前仓库不是完整提交物；存在 4 个提交阻塞项和若干 P1/P2 缺陷** |

---

## 0. 结论速览

| 维度 | 结论 | 说明 |
| --- | --- | --- |
| Java + GUI + MySQL | **符合** | Java 21、JavaFX 21、MySQL 8.4、JDBC、HikariCP、22 张表 |
| 信息录入/查询/记录查询/业务闭环 | **符合** | 学生画像、岗位、推荐、收藏/意向、学习路径、审计日志 |
| 扩展功能与创新 | **符合，且较强** | 五维可解释推荐、技能差距、学习路径、AI 降级、看板、权限审计 |
| 数据库设计 | **符合** | 22 表、外键、唯一约束、CHECK、索引、FULLTEXT |
| 权限与安全 | **基本符合，有缺口** | 三角色矩阵、PBKDF2、PreparedStatement、审计；但密码空格、登录锁定、密码复杂度有缺陷 |
| 测试 | **较好** | 222 例全绿；MatchEngine 95.9%、service 74.8%、非 UI 75.6% |
| GUI | **未验收** | UI 包 0% 覆盖，仓库无截图；本机 GLX 受限未能图像验证 |
| 可运行性 | **部分符合** | 开发机可跑；新 clone 的 `run.sh` 有 JDK/Maven 回退缺陷；DB 脚本 Windows 专用 |
| 报告/PPT/PDF | **未完成** | 只有 `report-skeleton.md`，没有 Word/PDF/PPT/截图 |
| 作业提交完整度 | **不符合** | 缺报告、PDF、PPT、截图、源码包；不能直接交 |

**一句话结论：**

> 代码本身是“能跑、能演示、有技术深度”的较好课程项目，超过普通图书借阅系统；但它是**代码仓库**，不是**期末提交包**。在补齐报告/PPT/截图、修复 4 个阻塞项之前，不能直接提交。

---

## 1. 审查方法与实际证据

### 1.1 构建

在隔离的临时 Maven 仓库中执行：

```bash
sh mvnw -B -DskipTests -Dmaven.repo.local=/tmp/skillmatch-m2 package
```

结果：**BUILD SUCCESS**，生成 `target/skillmatch.jar`（约 526 KB，thin jar）。

### 1.2 测试

使用临时 Docker MySQL 8.4（`127.0.0.1:3307`）执行：

```bash
export SKILLMATCH_DB_PASSWORD=review_app_pw
export SKILLMATCH_DB_ROOT_PASSWORD=review_root_pw
sh mvnw -B -Dmaven.repo.local=/tmp/skillmatch-m2 test
```

结果：

```text
Tests run: 222, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

### 1.3 覆盖率

`mvn verify` + JaCoCo 结果：

| 包 | 行覆盖 | 说明 |
| --- | ---: | --- |
| `recommendation` | 372 / 388 = **95.9%** | 达标（≥80%） |
| `service` | 702 / 938 = **74.8%** | 达标（≥60%） |
| `repository` | 864 / 1143 = **75.6%** | 较好 |
| `util` | 168 / 182 = **92.3%** | 好 |
| `config` | 56 / 62 = **90.3%** | 好 |
| `model` | 129 / 151 = **85.4%** | 好 |
| `exception` | 17 / 17 = **100%** | 好 |
| `database` | 186 / 203 = **91.6%** | 好 |
| `llm` | 307 / 456 = **67.3%** | 中等 |
| `ui` | **0 / 4496 = 0%** | **GUI 无自动化覆盖** |
| 根包 `SkillMatchApp` | **0 / 65 = 0%** | 启动入口无测试 |

### 1.4 GUI 验证

尝试 `mvn javafx:run`：

- 本机是远程 X 显示，GLX 被禁用，JavaFX 窗口只出现 10×10 的 `java` 窗口，无法正常截图；
- 日志没有出现应用异常，`SkillMatchApp.showFatal()` 已补 `stage.show()`，三个 FXML 已补 `Insets` 导入（P7 修复）；
- 因此本报告对 GUI 只做**静态代码审查**，不把“登录页已验证”当作本机证据；
- 仓库自身提交说明称“登录页实测可见并图像确认”，但仓库内**没有截图文件**，无法独立复核。

---

## 2. 已实现成果（量化）

| 项目 | 数量/结果 |
| --- | ---: |
| Git 跟踪文件 | 194 |
| 主代码 Java 文件 | 140 |
| 测试 Java 文件 | 23 |
| 主代码行数 | 约 15,540 行 |
| 测试代码行数 | 约 6,929 行 |
| UI 代码行数 | 约 7,497 行 |
| 数据库表 | 22 张 |
| 技能 | 70 个 / 11 个分类 |
| 岗位 | 13 个（10 PUBLISHED、2 DRAFT、1 ARCHIVED） |
| 专业 | 10 个 |
| 岗位类别 | 10 个 |
| 演示学生 | 4 名 |
| 演示账号 | 6 个（admin、advisor、student01–04） |
| 页面 | 19 个主功能页面（登录/注册另计） |
| 测试 | 222 例，0 失败、0 错误、0 跳过 |

### 2.1 实际推荐结果（测试库实测）

| 学生 | Top-1 | Top-2 | Top-3 | 置信度 |
| --- | --- | --- | --- | ---: |
| 张三（student01） | J01 Java 后端 **91.3** | J02 软件测试 66.0 | J09 全栈 61.8 | 1.000 |
| 李四（student02） | J03 前端 **83.2** | J09 全栈 51.5 | J08 产品助理 34.2 | 0.800 |
| 王五（student03） | J01 Java 后端 **52.0** | J02 软件测试 45.9 | J07 嵌入式 38.8 | 0.443 |
| 赵六（student04） | J04 数据分析 **81.2** | J05 算法 51.6 | J10 运营 35.0 | 0.725 |

这组数字说明：

- 四名学生的 Top-1 都落在各自期望方向上，推荐结果“看起来合理”；
- 张三高分、王五低分，能演示“高匹配/低匹配”的差异；
- 但**置信度口径有缺陷**：李四、赵六有项目但没有实习，置信度被扣了 0.2；按设计应按“项目或实习至少一类”计算。详见 §4.2。

---

## 3. 功能实现清单

| 功能 | 状态 | 证据/说明 |
| --- | --- | --- |
| 注册、登录、退出、角色 | ✅ | `AuthService`、`LoginController`、`RegisterController` |
| 学生基础信息 | ✅ | `StudentService`、`ProfilePage` |
| 技能标签与 1–5 等级 | ✅ | `SkillsPage`、`StudentSkillDao` |
| 项目经历 | ✅ | `ProjectsPage`、`ProjectDao` |
| 实习经历 | ✅ | `ExperiencesPage`、`ExperienceDao` |
| 证书 | ✅ | `CertificatesPage`、`CertificateDao` |
| 求职偏好 | ✅ | `PreferencePage`、`CareerPreferenceDao` |
| 岗位列表/详情/发布/下架 | ✅ | `JobService`、`JobListPage`、`JobDetailPage`、`JobAdminPage` |
| 技能/专业/类别字典管理 | ✅ | `DictionaryService`、`DictionaryAdminPage` |
| 五维推荐算法 | ✅ | `MatchEngine` |
| 推荐列表/匹配详情 | ✅ | `RecommendationPage`、`MatchDetailPage` |
| 推荐历史 | ✅ | `HistoryPage`、`RecommendationRunDao` |
| 学习路径 | ✅（固定 4 步） | `LearningPathService`、`LearningPathPage` |
| 收藏/申请意向 | ✅ | `JobInterestService`、`InterestPage` |
| 数据看板 | ✅（无筛选器） | `DashboardService`、`DashboardPage` |
| 用户管理/启停 | ✅ | `UserService`、`UserAdminPage` |
| 审计日志 | ✅ | `AuditLogDao`、管理端看板 |
| AI 求职助手 | ✅（默认关闭，本地降级） | `LlmService`、`AiAssistantPage` |
| 真实大模型调用 | ⚠️ 未实测 | 代码支持 OpenAI 兼容接口；测试用 Fake 客户端 |
| CSV 导出 | ❌ 未实现 | 设计 P2 项，仓库无 `CsvExporter` |
| 岗位描述解析 | ❌ 未实现 | 设计 P2 项，仓库无对应代码 |
| 管理列表分页 | ❌ 未实现 | 客户端过滤（GAP-11） |
| 登录失败锁定 | ❌ 未实现 | GAP-02 |
| 密码复杂度 | ❌ 未实现 | 仅限制 8–64 位（GAP-17） |
| 看板筛选器 | ❌ 未实现 | GAP-10 |

---

## 4. 推荐算法审查

### 4.1 公式与实现基本一致

`MatchEngine` 实现：

```text
总分 = 技能匹配 45
     + 求职意向 20
     + 专业背景 15
     + 项目实习 10
     + 成长潜力 10
```

技能分：

```text
coverage = min(学生等级 / 岗位最低等级, 1.0)
requiredCoverage = Σ(weight × coverage) / Σweight
preferredCoverage = Σ(weight × coverage) / Σweight
skillScore = 45 × (0.75 × requiredCoverage + 0.25 × preferredCoverage)
```

实现要点：

- 必需技能 75%、加分技能 25%；
- 无加分技能时，`preferredCoverage = requiredCoverage`；
- 权重 1.0–3.0；
- 各分项四舍五入到 0.1 后求和；
- 排序：总分 ↓、置信度 ↓、发布时间 ↓、岗位 id ↑；
- 匹配等级：≥85 高、70–84.9 较高、55–69.9 中等、<55 待提升。

这些与设计基本一致，且 `MatchEngineTest` 覆盖了完全匹配、缺核心技能、只有加分技能、等级高于要求、偏好为空、排序稳定、解释完整等场景。

### 4.2 严重缺陷：置信度的“经历完整度”算错

设计 v1.4 A.7 明确：

> 经历完整度：项目数 + 实习数 ≥ 1 → 1.0；项目数 + 实习数 = 0 → 0.0。

但实现是：

```java
// MatchEngine.java:429-432
/** 实习完整度:≥1 段 1.0,否则 0.0。 */
static double experienceCompleteness(StudentProfile p) {
    return p.experiences().isEmpty() ? 0.0 : 1.0;
}
```

也就是**只看实习，不看项目**。

实际影响（测试库）：

- 李四：有 2 个项目、无实习，置信度 **0.800**；按设计应为 **1.000**；
- 赵六：有 1 个项目、无实习，置信度 **0.725**；按设计应为 **0.925**；
- 张三：有项目 + 实习，置信度 1.000，正确；
- 王五：无项目、无实习，置信度 0.443，正确。

这不只是显示问题：

1. “画像完整度”被低估，学生看到 80% 会以为资料不全；
2. 置信度是排序的次级键，同分时可能影响排名；
3. 与设计文档、报告口径不一致，答辩时容易被问住。

**修复建议：**

```java
static double experienceCompleteness(StudentProfile p) {
    return (p.projects().isEmpty() && p.experiences().isEmpty()) ? 0.0 : 1.0;
}
```

并补一个“有项目、无实习”的单元测试。

### 4.3 其他算法偏差

| 项 | 设计 | 实现 | 影响 |
| --- | --- | --- | --- |
| 项目质量分 | 信息不完整 0–1 分 | 任意项目至少 1.0，1 个完整项目 1.5，2 个完整 2.0 | 对不完整项目略宽松，低风险 |
| 专业匹配 | 命中优先 5.5；不限专业 3.5；同大类 4 | 一致 | 无 |
| 毕业年份 | 未填 1.5；区间内 3；区间外 0 | 一致 | 无 |
| 分数显示 | 保留 1 位小数 | `formatScore` 去掉末尾 0（91.0 显示 91） | 轻微显示差异 |
| 画像为空 | 提示先完善画像，不生成推荐 | 仍可生成低分推荐 | 与设计口径不一致，建议提示 |
| 推荐评估 | 30 组标注样本、Precision@5/MRR/命中率 | 只用 4 名学生 × 10 个已发布岗位，每人只有 1 个相关岗位 | **评估说服力弱**，P@3/P@5 被数据规模锁死 |

### 4.4 评估结果解读

`Ev01EvaluationTest` 的结果：

| 学生 | 引擎 P@3 | 引擎 P@5 | 引擎 MRR | 基线 P@3 | 基线 P@5 | 基线 MRR |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 张三 | 0.333 | 0.200 | 1.000 | 0.333 | 0.200 | 1.000 |
| 李四 | 0.333 | 0.200 | 1.000 | 0.333 | 0.200 | 1.000 |
| 王五 | 0.333 | 0.200 | 1.000 | 0.333 | 0.200 | 1.000 |
| 赵六 | 0.333 | 0.200 | 1.000 | 0.333 | 0.200 | 1.000 |

这说明：

- 引擎和关键词基线在这组数据上**完全持平**，不能证明五维算法优于关键词匹配；
- 原因是每名学生只有 1 个相关岗位，P@3/P@5 的上限就是 0.333/0.200；
- 报告中可以诚实写“确定性可复现、Top-1 命中”，但**不能写“算法显著优于基线”**；
- 如果时间允许，建议补 20–30 组标注样本，或至少增加岗位数量/相关岗位数量，让评估有区分度。

---

## 5. 数据库、权限与安全审查

### 5.1 数据库：整体较好

- 22 张表，覆盖用户、学生、画像、岗位、推荐、收藏、学习路径、审计、LLM 日志；
- 外键、唯一约束、CHECK、索引齐全；
- `match_results.confidence DECIMAL(4,3)`、`total_score DECIMAL(5,1)` 与设计一致；
- `jobs` 有 `FULLTEXT ... WITH PARSER NGRAM`，支持中文搜索；
- `SchemaInitializer` + `DataSeeder` 幂等初始化；
- 测试夹具 `DbFixture` 会自建 `skillmatch_test` 并守卫 `SELECT DATABASE()`。

### 5.2 权限：矩阵基本落地

`AccessService`：

- 功能级 `requireRole`；
- 数据级 `checkStudentAccess`：
  - 学生只能访问本人；
  - ADMIN 全量；
  - ADVISOR 只能访问 `share_with_advisor=1` 的学生，且永远不能 EDIT；
  - 未登录 AUTH-003、禁用 AUTH-002、越权 AUTH-005。

测试覆盖了 21 + 12 个权限矩阵用例，说明权限是认真做过的。

### 5.3 安全：做得对的地方

- 密码使用 PBKDF2WithHmacSHA256，120,000 轮，随机盐，恒定时间比较；
- 所有业务 SQL 使用 `PreparedStatement`；
- 排序字段白名单，防 `ORDER BY` 注入；
- LIKE 通配符转义，防注入绕过；
- 大模型 API Key 只从环境变量读取；
- LLM 日志不记录 prompt/响应原文；
- 管理员代维护、岗位发布/归档/删除、用户启停、AI 辅导都有审计日志；
- 老师看不到手机号/邮箱，学生明细只显示授权学生。

### 5.4 安全/正确性缺陷

#### P0-1 密码首尾空格导致注册后无法登录

`ValidationUtils.PASSWORD = ^.{8,64}$` 允许空格；注册时：

```java
// AuthService.java:63
String hash = PasswordHasher.hash(password);
```

登录时：

```java
// AuthService.java:36
PasswordHasher.verify(safe(password), auth.passwordHash())
```

`safe()` 会 `trim()`。实测：

```text
registerHash(" abc12345 ")  = ...
loginVerify("abc12345")     = false
loginVerify(" abc12345 ")   = true
```

即：注册密码带首尾空格 → 登录必失败。

**修复：** 注册和登录统一不 trim 密码，或统一 trim 后哈希；同时禁止首尾空格。更推荐统一不 trim，并在注册时提示“密码不能以空格开头/结尾”。

#### P0-2 登录失败无锁定

连续错误登录没有锁定/限速（GAP-02）。课程 Demo 可以接受，但报告应写“已知限制”，不要宣称完整安全。

#### P1-1 密码复杂度未实现

只限制 8–64 位，不要求字母+数字（GAP-17）。如果报告/答辩说“密码复杂度校验”，会被打脸。

#### P1-2 两处外键错误没有前置校验

- `StudentService.savePreference` 未校验 `preferredCategoryId` 是否存在；
- `JobService.createJob` 未校验技能 id 是否存在。

传入不存在 id 时会抛 `DataAccessException("系统繁忙")`，而不是友好 `ValidationException`。无脏数据、事务会回滚，但文案不友好（GAP-15）。

#### P1-3 档案字段长度缺少校验

`updateOwnProfile` / `adminUpdateProfile` 只校验姓名、毕业年份、学历、专业，没有校验 `grade`、`bio` 长度；`grade` 数据库是 `VARCHAR(20)`，超长会触发 DB 异常。建议补：

```java
ValidationUtils.requireMaxLength(grade, "年级", 20);
ValidationUtils.requireMaxLength(bio, "个人简介", 1000);
```

#### P1-4 演示密码写在源码里

`DataSeeder` 内含 `Admin@123`、`Advisor@123`、`Student@123`。README 已说明是演示口令，课程 Demo 可接受；但提交前应：

- 在报告中明确“演示口令，仅本地种子数据”；
- 不要把演示口令写入报告截图/答辩 PPT 的敏感位置；
- 如果老师要求安全，改成随机口令或首次启动提示修改。

#### P2-1 `DataSeeder` 非事务

`seedIfEmpty` 先插用户，再插学生/画像；如果中途失败，下次启动看到 `users > 0` 会跳过，留下半截演示数据。建议把整个 seed 放进事务，或用 `seed_version` 标记。

#### P2-2 `JobDao` 分页无上限

`searchInternal` 对 `pageSize` 只做 `Math.max(1, ...)`，没有上限；当前 UI 固定 10，问题不大。若以后开放 API，建议限制 1–100。

#### P2-3 `StudentDao` 空毕业年份显示 0

`listAll` / `listSharedWithAdvisor` 用 `rs.getInt("graduation_year")`，NULL 会变成 0，管理列表显示“0”而不是“未填”。建议用 `Integer` + `wasNull()`。

---

## 6. 大模型模块审查

### 6.1 做得对的地方

- 大模型**不参与打分和排名**，只做解释、简历建议、模拟面试、求职问答；
- 默认关闭，未配置时自动走本地模板；
- 超时/网络错误/输出不合法自动降级；
- 输出必须是严格 JSON，字段完全匹配（多一个/少一个都拒绝）；
- 数组最多 5 条、单项长度限制；
- 禁用词检查（保证录用、包过、性别、年龄、民族、籍贯等）；
- 个人信息回流检查（姓名、学号、手机号、邮箱出现在输出中就拒绝）；
- `llm_logs` 只记元数据，不记 prompt/响应原文；
- 老师/管理员代学生使用时，审计和日志同事务写入。

### 6.2 缺口

| 项 | 说明 | 建议 |
| --- | --- | --- |
| 真实 API 未实测 | 测试用 Fake 客户端；仓库没有真实 Key，也没有真实调用记录 | 答辩前用一次真实 Key 跑通 4 类任务，截图留证 |
| 语义未校验 | 只校验 JSON 结构/禁用词/个人信息，没有校验“建议是否真的基于输入” | 报告如实写“结构校验 + 人工复核”，不要宣称“完全防幻觉” |
| `disclaimer` 可为空 | `stringField` 只限制长度，没有要求非空 | 补 `if (disclaimer.isBlank()) throw ...` |
| 禁用词可能误杀 | 合法建议中出现“年龄”等词也会被拒 | 可接受，降级为本地建议；报告说明 |
| 每日限额有竞态 | `countTodayByUser` 与调用之间没有锁，并发可超限 | 课程 Demo 可接受；生产需加锁/唯一约束 |
| `MATCH_EXPLAIN` 只校验 run 归属 | 没校验 jobId 是否在该 run 内 | UI 传入的是 run 内岗位；服务层可再校验 |

### 6.3 结论

大模型模块的**边界设计是对的**：本地算法保证核心可演示，LLM 只是增强。这比“让大模型直接推荐”更稳，也更适合课程答辩。

但当前只能证明“**支持接入 + 本地降级**”，不能证明“**真实大模型效果**”。如果用户希望演示真实 AI，需要自己配置 OpenAI 兼容 Key，并在答辩前实测。

---

## 7. UI 审查

### 7.1 页面覆盖

19 个主功能页面：

- 登录、注册；
- 学生：首页、基本信息、技能画像、项目、实习、证书、求职偏好、岗位库、岗位详情、智能推荐、匹配详情、推荐历史、学习路径、AI 助手、数据看板；
- 老师：数据看板、岗位库、学生工作区（只读）；
- 管理员：数据看板、岗位库、岗位管理、技能与专业管理、用户管理、收藏与意向。

### 7.2 优点

- JavaFX 21，FXML + CSS，界面比 Swing 更现代；
- 页面代码结构清晰，`Page` 基类统一 `build()` + `refresh()`；
- `UI.db()` 把数据库操作放到后台线程，避免界面卡死；
- 有加载态、空状态、错误提示、二次确认；
- 表格/对话框用代码构建，灵活度高；
- 三角色导航区分清楚；
- 老师进入学生工作区有“辅导模式/测试模式”横幅。

### 7.3 严重缺口

#### P0-3 GUI 没有自动化测试，也没有截图

- `ui` 包 0% 行覆盖，`SkillMatchApp` 0%；
- 仓库没有任何 PNG/JPG 截图；
- `implementation-notes §7` 的截图清单仍是 `⏳`；
- `qa-report` 明确写“纯截图项 12 条 → 明早人工”；
- 本机因远程 GLX 限制无法完成图像验证。

作业评分中“用户界面是否友好、操作便捷”占 **20 分**，这是不能靠“代码写了”拿分的，必须有截图/演示证据。

**建议：** 在 Windows 开发机上按 `qa-report` 的 12 条截图清单逐页走查，至少补：

1. 登录页；
2. 学生首页；
3. 技能画像/雷达图；
4. 岗位列表；
5. 岗位详情；
6. 推荐列表；
7. 匹配详情（分数拆解/优势/差距）；
8. 学习路径；
9. AI 助手（本地降级）；
10. 数据看板；
11. 岗位管理；
12. 用户管理。

#### P1-5 `run.sh` 在新 clone 上无法启动

`run.sh` 硬性要求 `../tools/jdk-21`：

```bash
# run.sh:23-27
if [ ! -d "$TOOLS/jdk-21" ]; then
  echo "未找到便携 JDK:$TOOLS/jdk-21" >&2
  exit 1
fi
```

即使机器有系统 JDK 21，也不会回退。

同时，`mvnw` 在 Git 中是 `100644`（无执行位），而 `run.sh` 用：

```bash
# run.sh:31-36
if [ ! -x "$MVN" ]; then MVN="$PWD/mvnw"; fi
if [ ! -x "$MVN" ]; then echo "未找到 Maven..."; exit 1; fi
```

所以新 clone 后 `bash run.sh` 会直接失败：

```text
未找到 Maven:缺少 ./mvnw 与 .../tools/maven,请按 README 准备
```

README 第 91 行写“用 `bash run.sh` 启动”是**不成立**的。

**修复建议：**

```bash
# JDK：优先 tools/jdk-21，其次 JAVA_HOME，其次系统 java
if [ -d "$TOOLS/jdk-21" ]; then
  export JAVA_HOME="$TOOLS/jdk-21"
elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  :
elif command -v java >/dev/null 2>&1; then
  export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")"
else
  echo "未找到 JDK 21" >&2; exit 1
fi

# Maven：优先 tools/maven，其次 sh ./mvnw（不要求执行位）
if [ -x "$TOOLS/maven/bin/mvn" ]; then
  MVN="$TOOLS/maven/bin/mvn"
elif [ -f "$PWD/mvnw" ]; then
  MVN="sh $PWD/mvnw"
else
  echo "未找到 Maven" >&2; exit 1
fi
```

或者更简单：README 明确要求 `chmod +x mvnw scripts/*.sh`，并把 `run.sh` 的 `-x` 改成 `-f`，用 `sh "$MVN"` 调用。

#### P1-6 `java -jar target/skillmatch.jar` 不可运行

`pom.xml` 没有 `maven-shade-plugin`，jar 的 MANIFEST 没有 `Main-Class`：

```text
no main manifest attribute, in target/skillmatch.jar
```

README 用的是 `mvn javafx:run`，所以开发机可运行；但如果老师/同学习惯 `java -jar`，会失败。建议：

- 方案 A：加 `maven-shade-plugin`，生成含 JavaFX 依赖的 fat jar；
- 方案 B：README 明确写“必须用 `mvn javafx:run` 或 `run.sh`，不要 `java -jar`”。

#### P1-7 数据库脚本 Windows 专用

`scripts/setup-db.sh` 使用：

- `cygpath`（Windows Git Bash 才有）；
- `tasklist`（Windows 命令）；
- `netstat -an`（Windows 格式）；
- MySQL 二进制路径 `C:\Program Files\MySQL\...`。

在 Linux/macOS 上无法直接运行。README 也写“Windows Git Bash 执行”。如果提交给老师的是 Windows 环境，可以；如果要求跨平台，需要补 Docker Compose 或 Linux 脚本。

**建议：** 加一个 `docker-compose.yml`（MySQL 8.4，3307，`db/init` 挂载），保留现有脚本作为 Windows 备选。

---

## 8. 交付材料缺口（最重要）

作业要求提交：

1. Word 报告；
2. PDF 报告；
3. PPT；
4. 源代码压缩包。

当前仓库：

| 交付物 | 状态 |
| --- | --- |
| Word 报告 | ❌ 只有 `docs/report-skeleton.md` 骨架 |
| PDF 报告 | ❌ 无 |
| PPT | ❌ 无 |
| 源代码压缩包 | ❌ 无（只有 Git 仓库） |
| 截图 | ❌ 无 |
| 报告图表 | ❌ 无（用例图、ER 图、架构图、流程图均待画） |
| 最终演示脚本 | ⚠️ 只有零散文档，没有 5–8 分钟定稿 |

### 8.1 报告骨架中的事实错误

`docs/report-skeleton.md:42` 写：

> 推荐算法：五维匹配（技能 / 证书 / 项目 / 实习 / 偏好）

这是**错的**。实际五维是：

```text
技能匹配 45
求职意向 20
专业背景 15
项目实习 10
成长潜力 10
```

证书只是“成长潜力”的子项，不是独立维度。报告如果照抄这句话，答辩时会被问住。

### 8.2 报告/ PPT 还缺的数字

可以直接使用本报告 §2.1 的实测数字：

- 张三 J01 91.3；
- 李四 J03 83.2；
- 王五 J01 52.0；
- 赵六 J04 81.2；
- 222 测试全绿；
- MatchEngine 95.9%、service 74.8%、非 UI 75.6%；
- 22 表、70 技能、13 岗位（10 已发布）、4 名演示学生。

但要注意：

- 不要写“算法显著优于基线”（当前评估持平）；
- 不要写“总覆盖率 ≥80%”（UI 0%，全量 33.1%）；
- 不要写“真实大模型已验证”（只验证了本地降级和 Fake 客户端）；
- 学习路径写“固定 4 步”，不要写“4–6 步”。

---

## 9. 缺陷清单（按优先级）

### P0：提交前必须修

| 编号 | 缺陷 | 证据 | 修复 |
| --- | --- | --- | --- |
| P0-1 | 密码首尾空格导致注册后无法登录 | `AuthService.java:36,63`；`ValidationUtils.java:15` | 注册/登录统一 trim 或统一不 trim；补测试 |
| P0-2 | 置信度“经历完整度”只算实习，不算项目 | `MatchEngine.java:429-432` | 改为项目或实习至少一类；补测试 |
| P0-3 | GUI 无自动化测试、无截图，界面 20 分无证据 | JaCoCo `ui` 0%；仓库无图片 | 按 12 条清单人工走查 + 截图 |
| P0-4 | 报告/PDF/PPT/源码包未完成 | 仓库无 docx/pdf/pptx/zip | 按 §10 行动清单补齐 |

### P1：提交前尽量修

| 编号 | 缺陷 | 证据 | 修复 |
| --- | --- | --- | --- |
| P1-1 | `run.sh` 新 clone 无法启动 | `run.sh:23-36`；README:91 | 回退系统 JDK/`sh mvnw` |
| P1-2 | `java -jar` 不可运行 | MANIFEST 无 Main-Class | 加 shade 或 README 说明 |
| P1-3 | 数据库脚本 Windows 专用 | `setup-db.sh` 用 cygpath/tasklist | 加 Docker Compose 或 Linux 脚本 |
| P1-4 | 登录失败无锁定 | GAP-02 | 加 5 次失败锁定 5 分钟，或报告写限制 |
| P1-5 | 密码复杂度未实现 | `PASSWORD=^.{8,64}$` | 要求字母+数字，补测试 |
| P1-6 | 两处外键错误无前置校验 | `savePreference`、`createJob` | 补存在性校验 |
| P1-7 | 档案 grade/bio 长度未校验 | `StudentService:118-177` | 补 `requireMaxLength` |
| P1-8 | 报告骨架“五维”写错 | `report-skeleton.md:42` | 改成技能/意向/背景/经历/潜力 |
| P1-9 | 真实大模型未实测 | 测试用 Fake 客户端 | 用真实 Key 跑 4 类任务并截图 |
| P1-10 | 算法评估样本太少 | 4 学生 × 10 岗位 | 补 20–30 组标注或扩大岗位集 |

### P2：可写进“已知不足”

| 编号 | 缺陷 | 说明 |
| --- | --- | --- |
| P2-1 | CSV 导出未实现 | 设计 P2 项 |
| P2-2 | 岗位描述解析未实现 | 设计 P2 项 |
| P2-3 | 管理列表无分页 | 客户端过滤，种子量级无压力 |
| P2-4 | 看板筛选器未实现 | GAP-10 |
| P2-5 | 审计标签未在用户管理页展示 | GAP-11 |
| P2-6 | `DataSeeder` 非事务 | 中途失败可能留下半截数据 |
| P2-7 | `JobDao` pageSize 无上限 | UI 固定 10，当前无风险 |
| P2-8 | 空毕业年份显示 0 | `StudentDao` 列表映射 |
| P2-9 | `formatScore` 去掉末尾 0 | 91.0 显示 91，轻微 |
| P2-10 | 每日 LLM 限额有竞态 | 课程 Demo 可接受 |
| P2-11 | `OpenAiCompatibleLlmClient` 跟随重定向 | 生产环境建议 `NEVER` |
| P2-12 | `SkillMatchApp` 根包 0% 覆盖 | 启动入口无测试 |

---

## 10. 提交前行动清单（建议顺序）

### 第 1 步：修 4 个 P0（约 1 天）

1. **修密码空格**：统一 trim 或禁止首尾空格，补 `PasswordHasherTest`；
2. **修置信度**：`experienceCompleteness` 改为项目或实习至少一类，补 `MatchEngineTest`；
3. **补 GUI 截图**：在 Windows 开发机按 12 条清单走查，保存到 `docs/screenshots/`；
4. **补报告/PPT/PDF/源码包**：先按 `report-skeleton.md` 写，再导出。

### 第 2 步：修 P1（约 0.5–1 天）

5. 修 `run.sh` 的 JDK/Maven 回退；
6. 加 fat jar 或 README 说明；
7. 加 Docker Compose（可选但推荐）；
8. 补登录锁定/密码复杂度（或报告写限制）；
9. 补 `savePreference`/`createJob` 存在性校验；
10. 补 grade/bio 长度校验；
11. 改报告骨架“五维”错误；
12. 用真实 Key 跑一次 LLM，截图；
13. 扩大算法评估样本（可选）。

### 第 3 步：材料定稿（约 1 天）

14. Word 报告按模板五章：制作动机、文献探讨、设计需求、设计内容、实用性与总结；
15. 报告格式：中文宋体小四、英文数字 Times New Roman、两端对齐、固定行距 24 磅、段首空两字符；
16. 插入图：用例图、业务流程图、系统架构图、ER 图、算法流程图、页面截图、测试结果表、算法对比表；
17. PPT 12 页，5–8 分钟；
18. 导出 PDF，检查字体嵌入；
19. 源码包：`git archive` 或手动打包，排除 `.env`、`target/`、`.m2/`、`*.log`；
20. 命名：`学号+姓名`；如果每人一套，按每人命名；如果小组一份，按老师要求组合；
21. 每位同学都要上传优学院（作业原文要求）。

---

## 11. 最终结论

### 11.1 代码层面

**这是一个明显高于普通课程作业的实现**：

- 140 个主代码 Java 文件、22 张表、19 个页面；
- 三角色权限、审计、事务、PBKDF2、PreparedStatement；
- 五维可解释推荐、学习路径、AI 降级、数据看板；
- 222 个测试全绿，核心算法覆盖率 95.9%；
- 不是“表单 + 假推荐”，推荐分数、优势、差距、解释都来自真实计算。

### 11.2 提交层面

**目前还不能直接交**，原因是：

1. 报告/PDF/PPT/截图/源码包都没完成；
2. GUI 没有验收证据，界面 20 分风险最大；
3. `run.sh` 在新 clone 上无法启动，老师/同学复现会卡住；
4. 置信度算法有明确缺陷，报告数字会与设计不一致；
5. 密码空格 bug 会让注册用户登录失败；
6. 报告骨架把“五维”写错。

### 11.3 建议

把当前仓库定位为：

> **“功能基本完成、测试较强的代码基线”**，而不是“最终提交版”。

先修 4 个 P0，再补材料；P1/P2 可以在报告“已知不足”里如实写。这样既不虚假宣传，也能保住“功能完整性 + 技术深度”的分数。

---

## 附录：审查复现命令

```bash
# 1) clone
git clone https://github.com/baishuyue/skillmatch
cd skillmatch

# 2) 启动临时 MySQL 8.4（3307）
docker run -d --name skillmatch-review-mysql \
  -e MYSQL_ROOT_PASSWORD=review_root_pw \
  -e MYSQL_DATABASE=skillmatch \
  -e MYSQL_USER=skillmatch \
  -e MYSQL_PASSWORD=review_app_pw \
  -p 127.0.0.1:3307:3306 mysql:8.4

# 3) 测试
export SKILLMATCH_DB_PASSWORD=review_app_pw
export SKILLMATCH_DB_ROOT_PASSWORD=review_root_pw
export MAVEN_USER_HOME=/tmp/skillmatch-maven-home
sh mvnw -B -Dmaven.repo.local=/tmp/skillmatch-m2 test

# 4) 覆盖率
sh mvnw -B -Dmaven.repo.local=/tmp/skillmatch-m2 verify
# 打开 target/site/jacoco/index.html
```

> 注意：以上口令仅用于临时审查容器，不是项目正式口令；正式环境请用 `.env` 中的随机口令。

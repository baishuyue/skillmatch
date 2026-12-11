# SkillMatch 最终优化方案（2026-12-11）

| 项目 | 内容 |
| --- | --- |
| 基线 | GitHub `baishuyue/skillmatch`，commit `8f44b08` |
| 当前状态 | v2.0 已实现；v3.0/v4.0 只有设计文档；23 表；18 张截图；提交说明称 371 例全绿 |
| 本文范围 | ① 最新代码缺陷与 bug；② 功能优化；③ V3/V4 算法执行计划；④ 可直接执行的 UI 优化方案；⑤ 时间表与验收 |
| 审查方式 | 静态读码 + 截图抽查；按要求**未安装环境、未运行 Maven/测试**，371 例为提交说明口径，未独立复跑 |
| 一句话结论 | **先修 P0 缺陷和交付一致性，再做 v2.1 低风险算法增强 + UI 阶段 1；v3 可选，v4 保留为设计，不建议现在硬上** |

> **执行状态更新（2026-12-11 夜，P9 收尾）**：本计划已执行完毕——v2.1/v3.0 已实现，v4.0 的 35 维特征、多路召回、Pairwise LR、Platt 校准、MMR、归因与模型回退均已落地为可运行链路，并按预注册闸门实测决定默认版本为 v3.0（v4 在 EV-02 的 nDCG@5 0.9852 低于 v2.0 的 1.0000，G1 未过；详见 `docs/pipeline/eval-report-v4.md`）。下文表格中「v4 未实现」「371 例」等为计划制定时的现状快照，当前测试基线为 484 例全绿。

---

## 0. 执行摘要

### 0.1 当前真实状态

| 维度 | 状态 |
| --- | --- |
| 核心 Java/GUI/MySQL | ✅ 符合作业要求 |
| v2.0 算法 | ✅ 已实现（置信度、密码、项目质量、BIZ-007、技能归一化） |
| v3.0 图谱/PPR/Dijkstra | ❌ 只有设计，未实现 |
| v4.0 LTR/35 维特征/MMR | ❌ 只有设计，未实现 |
| 高级功能三件套 | ✅ 简历诊断、竞争力、岗位竞争度已实现 |
| GUI 截图 | ✅ 18 张 1280×780 |
| 报告/PDF/PPT/源码包 | ⚠️ GitHub 仓库没有，README 称已完成；需核验 |
| 测试 | ⚠️ 提交说明 371 例；未独立复跑 |
| 文档一致性 | ❌ 多份文档仍写 222 例/22 表 |
| 终验收遗留 | ❌ R1/R2/R3/R4 未完全闭合 |

### 0.2 三条执行轨道

```text
Track A：交付收尾（P0，必须）
  修 bug → 统一文档 → 核验四件套 → 处理终验收 R1–R4

Track B：算法增强（P1，择优）
  v2.1 低风险增强（反事实 + MMR + 可选缺口惩罚）
  v3 最小闭环（可选，2–3 天）
  v4 保留为设计（不建议现在实现）

Track C：UI 优化（P1，建议）
  阶段 1：CSS + 组件级 polish（0.5–1 天）
  阶段 2：4 个重点页面重排（1–2 天）
  阶段 3：可选深色模式/动画（0.5 天）
```

### 0.3 推荐决策

> **时间只够做一条线：先 Track A，再 Track C 阶段 1，最后 Track B 的 v2.1。**  
> **v3/v4 不要在报告里写成已实现；v4 保留为设计章节/后续工作。**

---

# 第一部分：最新代码缺陷与 bug

## 1. P0：提交前必须修

### D-01 简历诊断删除权限错误

**证据：**

```java
// ResumeAnalysisService.java:200
boolean own = row.userId() == session.userId();
```

**问题：**

管理员代学生分析时，`resume_analyses.user_id` 是管理员，`student_id` 是学生。学生本人看到这条记录，却因为 `row.userId() != session.userId()` 无法删除。

**影响：**

- 违反“学生可删除本人诊断记录”的隐私承诺；
- 老师/管理员代诊断后，学生无法清理自己的数据；
- 答辩演示时可能被问“为什么我删不掉”。

**修复：**

```java
boolean own = row.studentId() != null
        && studentDao.findByUserId(session.userId())
            .map(s -> s.id() == row.studentId())
            .orElse(false);
```

或者：允许 `row.studentId()` 对应的学生删除；管理员删他人写审计。

**验收：**

- 学生本人可删除自己记录；
- 学生不能删除他人记录；
- 管理员可删任意记录并写审计；
- 老师不能删除。

---

### D-02 竞争力“项目质量”口径错误

**证据：**

```java
// CompetitivenessService.java:252-254
long completeProjects = profile.projects().stream()
        .filter(p -> ResumeScorer.isCompleteEntry(p.description()))
        .count();
```

**问题：**

只检查 `description` 是否含“动作 + 数字 + 结果”，没有检查 `role`、`techStack`。

而设计和 `MatchEngine.isCompleteProject` 的“完整项目”是：

```text
角色 + 技术栈 + 描述 三项都非空
```

**实际表现：**

截图 `15-competitiveness.png` 中张三有 2 个项目，但竞争力页显示：

```text
「项目质量」较同伴中位数还有提升空间（当前 0.00，中位数 0.33）
```

这是明显误导。

**修复：**

```java
long completeProjects = profile.projects().stream()
        .filter(MatchEngine::isCompleteProject)
        .count();
```

或者明确写“竞争力项目质量按简历证据口径”，但报告/页面要说明，不能让用户看到 0.00。

**验收：**

- 张三项目质量不再为 0.00；
- 与 `MatchEngine.isCompleteProject` 口径一致；
- 补测试：有项目但描述不含数字时，项目质量应按完整项目口径计算。

---

### D-03 `run.bat` 仍硬依赖 `tools\jdk-21`

**证据：**

```bat
rem run.bat:20-25
if not exist "%TOOLS%\jdk-21\bin\java.exe" (
  echo 未找到便携 JDK:%TOOLS%\jdk-21
  exit /b 1
)
set "JAVA_HOME=%TOOLS%\jdk-21"
```

**问题：**

`run.sh` 已有回退链，但 `run.bat` 没有。老师/同学在没有 `tools\jdk-21` 的 Windows 机器上双击 `run.bat` 会直接失败。

**修复：**

对齐 `run.sh`：

```text
tools\jdk-21 → JAVA_HOME → PATH 里的 java
```

**验收：**

- 删除 `tools\jdk-21` 后，`run.bat` 仍能用系统 JDK 21 启动；
- 找不到 JDK 时提示清晰；
- 不改业务代码。

---

### D-04 多份文档仍停留在 222 例 / 22 表

**证据：**

| 文档 | 仍写 |
| --- | --- |
| `docs/assignment-compliance.md:24-35` | 22 表、222 测试、无截图、报告未完成 |
| `docs/optimization-plan.md:28` | 222 测试 |
| `docs/report-skeleton.md:41,46` | 22 表、222 例、EV-01 |
| `docs/implementation-notes.md` | 222/371 混用 |

**影响：**

- 报告数字与代码不一致；
- 终验收 R4 已指出源码包内 README 状态块过期；
- 答辩时被问“到底多少测试/多少表”会暴露。

**修复：**

统一为：

```text
23 表、371 测试、18 张截图、v2.0、高级功能三件套
```

历史快照可以保留，但必须标注“2026-12-10 快照”。

**验收：**

- 全仓库 grep 不到无标注的“222 例全绿”“22 表”；
- README、报告、PPT、源码包 README 数字一致。

---

### D-05 四件套不在 GitHub 仓库，README 却称已完成

**证据：**

```text
README.md:25
提交材料已完成：报告 Word/PDF、汇报 PPT、源码包四件套已备齐
```

但仓库内没有 `.docx` / `.pdf` / `.pptx` / `.zip`。终验收评审说它们在 `../deliverables/`，不在仓库。

**影响：**

- 无法从 GitHub 核验；
- 如果本地/优学院没有，直接缺考；
- README 的“已完成”可能不实。

**修复：**

1. 确认四件套在本地/优学院；
2. 确认两位组员各自一套；
3. 确认命名“学号+姓名”；
4. 源码包排除 `.env`、`target/`、`.m2/`；
5. 如果要放 GitHub，放 `submission/` 或 `deliverables/`（不含敏感信息）。

**验收：**

- 四件套存在、可打开、命名正确；
- 两位组员都能独立上传；
- 源码包解压后按 README 可运行。

---

### D-06 终验收 R1–R4 未完全闭合

**证据：**

`docs/pipeline/final-acceptance-review.md` 仍列：

- **R1**：5 张截图可见“公司”（02-home、04-jobs、05-job-detail、06-recommendation、11-job-admin）；
- **R2**：报告/PPT 写“管理员可查看审计日志与 AI 用量”，实际没有页面；
- **R3**：`run.bat` 无 JDK 回退、tools 在仓库外；
- **R4**：源码包内 README 状态块过期。

**影响：**

- 如果按“出现即 FAIL”的红线，R1 不达标；
- R2 是“把未做的事写成已做”，答辩会被问住；
- R3/R4 影响可运行性和数字一致性。

**修复：**

- R1：二选一——豁免并在交付说明记录，或改 UI 文案重截；
- R2：加“审计与 AI 用量”页面，或删除报告/PPT 表述；
- R3：修 `run.bat`，README 写清 tools 路径；
- R4：更新源码包 README 后重新 `git archive`。

**验收：**

- 终验收报告中的 R1–R4 有明确结论；
- 报告/PPT 与代码一致；
- 源码包 README 数字正确。

---

## 2. P1：提交前尽量修

### D-07 登录锁定可被大小写变体绕过（GAP-23）

**证据：**

```java
// AuthService.java:54-64
String user = safe(username);
lockout.checkLocked(user);
...
lockout.onFailure(user);
```

**问题：**

`safe()` 只 trim，不转小写。MySQL `utf8mb4_0900_ai_ci` 用户名比较不区分大小写，所以：

```text
student01 / Student01 / STUDENT01
```

是同一个账号，但锁定计数各算各的 5 次。

**修复：**

```java
AuthUser auth = userDao.findAuthByUsername(user).orElse(null);
String canonical = auth != null ? auth.username() : user;
lockout.checkLocked(canonical);
...
lockout.onFailure(canonical);
```

**验收：**

- 大小写变体共享同一锁定计数；
- 5 次失败后锁定；
- 正确口令在锁定期内仍拒绝。

---

### D-08 `run.sh` Maven 检查用 `-f`，不是 `-x`

**证据：**

```bash
if [ -f "$TOOLS/maven/bin/mvn" ]; then
  MVN_CMD=("$TOOLS/maven/bin/mvn")
```

**问题：**

文件存在但没有执行位时，`exec` 失败。

**修复：**

```bash
if [ -x "$TOOLS/maven/bin/mvn" ]; then
```

或者用 `sh` 调用。

---

### D-09 README 启动命令与脚本权限不一致

**证据：**

```text
README: scripts/setup-db.sh init
README: ./mvnw test
```

但仓库中脚本模式为 100644，直接执行会 Permission denied。

**修复：**

统一写：

```bash
bash scripts/setup-db.sh init
sh ./mvnw test
```

或者在 README 开头说明：

```bash
chmod +x mvnw scripts/*.sh
```

---

### D-10 岗位竞争度 123/124 口径容易混淆

**证据：**

```java
// JobCompetitionService.java:148-155
int rankTotal = pool.size();
if (subjectId != null) {
    ...
    rankTotal = pool.size() + 1;
}
```

**表现：**

截图 `17-job-competition.png`：

```text
匹配候选人：50 / 123
你的覆盖率：94%，排名 4 / 124
```

**问题：**

123 是“排除本人后的候选人池”，124 是“含本人”。页面没有解释，用户会以为数字矛盾。

**修复：**

统一口径：

- 候选人池含本人 → 124；
- 或明确写“候选人池 123 + 本人 = 124”。

**验收：**

- 页面数字自洽；
- 报告/截图说明口径。

---

### D-11 没有审计日志 / AI 用量页面

**证据：**

`DashboardService.load()` 返回 `recentAudits`、`recentLlmLogs`，但 UI 没有页面使用它们。

**影响：**

- 报告/PPT 若写“管理员可查看审计日志与 AI 用量”，就是不实；
- 终验收 R2 未闭合。

**修复：**

新增管理员页面“审计与 AI 用量”：

- 上表：审计日志（时间、操作人、动作、对象、详情）；
- 下表：AI 用量（时间、用户、场景、模型、状态、tokens、耗时、错误码）；
- 只读；
- 不展示敏感信息；
- 支持按动作/用户/时间筛选。

**验收：**

- 管理员可查看；
- 学生/老师无权限；
- 报告/PPT 的表述变成真实。

---

### D-12 管理列表无分页、看板无筛选（已知 GAP）

**证据：**

`implementation-notes` GAP-10/GAP-11。

**影响：**

- 种子数据量小，不影响演示；
- 报告“已知不足”可以写；
- 不建议现在改，除非时间富余。

---

### D-13 合成同伴技能稀缺度是近似（GAP-22）

**证据：**

`JobCompetitionService.SyntheticCandidate.masters()` 用“权重降序前缀掌握”近似。

**影响：**

- 只影响“技能稀缺度”分量；
- 报告已登记；
- 不需要现在改。

---

### D-14 简历解析是启发式（GAP-19）

**证据：**

`ResumeParser` 用关键词/行长度识别段落，内置中文别名表。

**影响：**

- 复杂简历可能漏段落；
- 课程 Demo 可接受；
- 报告写“启发式解析，不是专业 NLP”。

---

### D-15 大模型默认关闭，未做真实 API 验证

**证据：**

`llm.enabled=false`；测试用 Fake 客户端。

**影响：**

- 只能证明“支持接入 + 本地降级”；
- 不能宣称“真实大模型效果”；
- 报告要写清楚。

---

## 3. P2：可写进“已知不足”

| 编号 | 问题 | 说明 |
| --- | --- | --- |
| D-16 | `DataSeeder` 非事务 | 中途失败可能留下半截演示数据 |
| D-17 | `JobDao` pageSize 无上限 | UI 固定 10，当前无风险 |
| D-18 | 空毕业年份显示 0 | `StudentDao` 列表映射 |
| D-19 | `formatScore` 去掉末尾 0 | 91.0 显示 91 |
| D-20 | 每日 LLM 限额有竞态 | 课程 Demo 可接受 |
| D-21 | `OpenAiCompatibleLlmClient` 跟随重定向 | 生产建议 `NEVER` |
| D-22 | `SkillMatchApp` 根包 0% 覆盖 | 启动入口无测试 |
| D-23 | `CompetitivenessService` 用 `MatchEngine.compute` 只取 preference | 性能浪费，可优化 |
| D-24 | 岗位竞争度薪资中位数含当前岗位 | 影响很小 |
| D-25 | `PiiRedactor` 可能过度替换常见姓名子串 | 隐私优先，可接受 |
| D-26 | `ResumeParser` 标题启发式可能误判 | 测试已覆盖常见场景 |

---

# 第二部分：功能优化方案

## 4. 功能优先级

### 4.1 必须做（P0）

| 编号 | 功能 | 原因 | 工作量 |
| --- | --- | --- | --- |
| F-01 | 审计日志 / AI 用量页面 | 修复 R2，让报告/PPT 表述真实 | 0.5 天 |
| F-02 | 修 D-01/D-02/D-03/D-04/D-05/D-06 | 交付收尾 | 1 天 |

### 4.2 高价值、低成本（P1，建议做）

| 编号 | 功能 | 价值 | 工作量 | 风险 |
| --- | --- | --- | --- | --- |
| F-03 | 简历导出 Markdown/HTML | 诊断闭环，答辩演示完整 | 0.5–1 天 | 低 |
| F-04 | 岗位订阅/提醒 | 求职闭环 | 0.5 天 | 低 |
| F-05 | 看板筛选/分页 | 改善体验 | 0.5 天 | 低 |
| F-06 | CSV 导出 | 报告数据 | 0.5 天 | 低 |

### 4.3 不建议现在做

| 功能 | 原因 |
| --- | --- |
| PDF/DOCX 简历上传 | 需要 PDFBox/POI，解析边界多，拖进度 |
| 真实支付/订阅 | 与课程作业无关 |
| 真实招聘数据接入 | 合规/反爬/清洗成本高 |
| 复杂角色审批流 | 超出课程范围 |
| 微服务/前后端分离 | 见第 8 节，当前不建议 |

---

## 5. 功能详细设计

### 5.1 F-01 审计日志 / AI 用量页面

**页面：** 管理员导航新增“审计与 AI 用量”。

**数据：**

- `audit_logs`：时间、操作人、动作、对象类型、对象 ID、详情；
- `llm_logs`：时间、用户、场景、模型、状态、prompt tokens、completion tokens、耗时、错误码。

**UI：**

```text
┌──────────────────────────────────────────────┐
│ 审计与 AI 用量                                │
│ [审计日志] [AI 用量]                          │
│ 筛选：动作 / 用户 / 时间                      │
│ ┌──────────────────────────────────────────┐ │
│ │ 时间 | 操作人 | 动作 | 对象 | 详情        │ │
│ └──────────────────────────────────────────┘ │
│ 分页 / 导出 CSV（可选）                       │
└──────────────────────────────────────────────┘
```

**权限：**

- 仅 ADMIN；
- 只读；
- 不展示密码、API Key、简历原文；
- 访问本身写审计（可选）。

**测试：**

- 管理员可访问；
- 学生/老师 AUTH-004；
- 空列表；
- 分页；
- 详情 JSON 可读。

**验收：**

- 报告/PPT 的“审计日志与 AI 用量”表述变成真实；
- 终验收 R2 关闭。

---

### 5.2 F-02 修 D-01/D-02/D-03/D-04/D-05/D-06

按第一部分逐项修复，补测试，跑 371 例。

---

### 5.3 F-03 简历导出

**目标：** 把“简历诊断 → 优化建议 → 导出”闭环。

**输入：** 学生画像 + 目标岗位 + 用户确认。

**输出：**

- Markdown（`.md`）；
- HTML（`.html`，可浏览器打印为 PDF）；
- 可选：纯文本。

**模板：**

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

## 证书
- 软考初级程序员
- CET-4
```

**实现：**

- `ResumeExportService`：根据画像 + 岗位生成 Markdown/HTML；
- `ResumeExportPage`：预览 + 选择格式 + 保存文件；
- 使用 `FileChooser`；
- 导出前 PII 检查/提示；
- 不含手机号/邮箱，除非用户主动填写。

**测试：**

- Markdown 结构正确；
- HTML 可打开；
- 空画像；
- 目标岗位缺失；
- 文件写入失败提示。

**验收：**

- 能导出 `.md`/`.html`；
- 内容与画像一致；
- 不含真实隐私；
- 报告/PPT 可展示。

---

### 5.4 F-04 岗位订阅/提醒

**目标：** 保存筛选条件，新岗位发布时提醒。

**数据：**

```sql
job_alerts(
  id, user_id, category_id, city, salary_min, salary_max,
  employment_type, remote_preference, enabled, created_at
)
```

**流程：**

1. 学生保存筛选条件；
2. 管理员发布岗位；
3. 系统匹配；
4. 学生首页显示“新岗位提醒”。

**UI：**

- 岗位列表页“保存为订阅”按钮；
- 首页提醒卡片；
- 可取消订阅。

**测试：**

- 保存/取消；
- 新岗位匹配；
- 不匹配不提醒；
- 权限。

**验收：**

- 能保存条件；
- 发布匹配岗位后提醒；
- 不发邮件/短信，只做本地提醒。

---

### 5.5 F-05 看板筛选/分页

**目标：** 改善管理端体验。

**内容：**

- 看板按专业/方向/年级筛选；
- 用户/意向列表分页；
- 岗位管理分页。

**优先级：** 低于 F-01/F-03/F-04；时间够再做。

---

### 5.6 F-06 CSV 导出

**目标：** 管理端导出岗位/推荐/审计数据，方便报告。

**实现：**

- `CsvExporter` 工具类；
- 岗位列表导出；
- 推荐结果导出；
- 审计日志导出。

**注意：**

- CSV 注入防护（以 `= + - @` 开头的单元格加 `'`）；
- UTF-8 BOM，Excel 打开不乱码；
- 不导出敏感字段。

---

# 第三部分：V3/V4 算法优化执行计划

## 6. 算法现状

| 版本 | 状态 | 说明 |
| --- | --- | --- |
| v1.0 | 历史基线 | 原规则 |
| v2.0 | ✅ 已实现 | 置信度、密码、项目质量、BIZ-007、技能归一化 |
| v3.0 | ❌ 只有设计 | 技能图谱 + PPR + Dijkstra |
| v4.0 | ❌ 只有设计 | 多路召回 + 35 维特征 + Pairwise LTR + 校准 + MMR |

**EV-02 结论：**

```text
v2.0 与 v1.0 的 P@3 / MRR / nDCG 持平；
v2.0 的提升主要在置信度和技能名归一化，不是排序质量。
```

所以：

> **如果目标是“算法提升”，v2.0 还不够；但不要直接跳 v4。**

---

## 7. 推荐路线：v2.1 → v3 可选 → v4 设计

### 7.1 v2.1 低风险增强（1–2 天，推荐）

#### 7.1.1 缺口惩罚

```text
skillScore = 45 × (0.75×requiredCoverage + 0.25×preferredCoverage)
          - 5 × (1 - requiredCoverage)
```

- 必需技能全覆盖 → 不扣；
- 必需技能全缺 → 最多扣 5；
- 配置开关 `recommendation.gap_penalty=5`，默认先关闭；
- 评估后再开。

#### 7.1.2 MMR 多样性

```text
MMR = argmax [ 0.7 × relevance - 0.3 × max sim(j,k) ]
```

- `sim` 用类别/城市/技能集合 Jaccard；
- 只影响 Top-N，不影响 Top-1；
- 配置 `recommendation.mmr=true`；
- 评估 Diversity@5。

#### 7.1.3 反事实解释

对每个差距技能：

```text
x' = x with level(g) = 3
s' = w · x'
delta = s' - s
```

展示：

```text
如果把 RabbitMQ 从 1 级补到 3 级，匹配分预计 +2.8。
```

- 纯计算；
- 不改排序；
- 不改数据库；
- 答辩效果最好。

#### 7.1.4 评估 EV-03

| 指标 | 说明 |
| --- | --- |
| P@3 / P@5 | 排序相关性 |
| MRR | 第一个相关岗位排名 |
| nDCG@5 | 分级相关性 |
| Diversity@5 | 多样性 |
| 反事实有效率 | delta > 0 的比例 |
| Top-1 稳定性 | 4 名演示学生不变 |

**验收：**

- v2.1 P@3/MRR 不低于 v2.0；
- Diversity@5 有提升；
- Top-1 不变；
- 反事实可复现。

---

### 7.2 v3 最小闭环（2–3 天，可选）

**目标：** 技能图谱 + PPR + Dijkstra 学习路径，作为 v2 的特征/解释增强，不替代 v2。

#### 7.2.1 数据

```sql
CREATE TABLE skill_aliases (
  id BIGINT UNSIGNED AUTO_INCREMENT,
  skill_id BIGINT UNSIGNED NOT NULL,
  alias VARCHAR(100) NOT NULL,
  source VARCHAR(50) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_alias (alias),
  CONSTRAINT fk_alias_skill FOREIGN KEY (skill_id) REFERENCES skills(id) ON DELETE CASCADE
);

CREATE TABLE skill_relations (
  id BIGINT UNSIGNED AUTO_INCREMENT,
  from_skill_id BIGINT UNSIGNED NOT NULL,
  to_skill_id BIGINT UNSIGNED NOT NULL,
  relation_type ENUM('PREREQUISITE','RELATED','CO_OCCURS') NOT NULL,
  weight DECIMAL(3,2) NOT NULL DEFAULT 1.0,
  source VARCHAR(50) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_relation (from_skill_id, to_skill_id, relation_type),
  CONSTRAINT fk_rel_from FOREIGN KEY (from_skill_id) REFERENCES skills(id) ON DELETE CASCADE,
  CONSTRAINT fk_rel_to FOREIGN KEY (to_skill_id) REFERENCES skills(id) ON DELETE CASCADE,
  CONSTRAINT chk_rel_weight CHECK (weight BETWEEN 0 AND 1),
  CONSTRAINT chk_rel_no_self CHECK (from_skill_id <> to_skill_id)
);
```

#### 7.2.2 种子关系

至少：

- 20 条 PREREQUISITE；
- 20 条 RELATED；
- 30 条 CO_OCCURS。

示例：

```text
Java → Spring Boot / MyBatis / JUnit
SQL → MySQL
Python → Pandas / PyTorch
JavaScript → Vue / React
Linux → Docker → Kubernetes
数据结构 → 算法
机器学习 → 深度学习
```

#### 7.2.3 代码

```text
graph/
├── SkillGraph
├── GraphEdge
├── RelationType
├── GraphLoader
├── PersonalizedPageRank
└── LearningPathFinder
```

#### 7.2.4 集成

- PPR 结果作为 `graphAffinity` 特征；
- 技能分可按 `0.8×exact + 0.2×graph` 混合；
- Dijkstra 生成 4–6 步学习路径；
- 图为空时回退 v2；
- 不改变 v2 黄金数字（或可配置）。

#### 7.2.5 测试

- 图构建；
- PPR 收敛/确定性；
- Dijkstra 最短路径/无路径/环；
- 回退 v2；
- 4 名演示学生 Top-1 不变。

**验收：**

- 图谱可用时走 v3；
- 不可用自动回退 v2；
- 学习路径可解释；
- 不破坏 371 测试。

---

### 7.3 v4 最小闭环（3–5 天，不建议现在做）

**目标：** 35 维特征 + Pairwise LR + 校准 + MMR。

**前提：**

- 核心/报告/四件套已稳定；
- 至少有 3–5 天；
- 能接受合成数据评估；
- 不影响 v2 兜底。

**内容：**

- 35 维特征；
- 合成数据 10k；
- Pairwise Logistic Regression；
- Platt 校准；
- MMR 重排；
- EV-04 评估；
- 模型文件/降级。

**结论：**

> **现在不建议做 v4。** 保留为报告“设计章节/后续工作”，不要写成已实现。

---

## 8. 算法与报告口径

| 状态 | 报告写法 |
| --- | --- |
| v2.0 已实现 | “实现了 v2.0 规则推荐” |
| v2.1 已实现 | “在 v2.0 上增加反事实/MMR/缺口惩罚，EV-03 评估” |
| v3 未实现 | “设计了技能图谱/PPR/Dijkstra，作为后续工作” |
| v4 未实现 | “设计了 LTR/35 维特征，作为后续工作” |

**不要写：**

- “实现了 v3/v4”；
- “算法显著优于基线”（除非 EV-03 证明）；
- “真实招聘效果”；
- “企业级生产系统”。

---

# 第四部分：UI 优化方案（可直接执行）

## 9. 当前 UI 评估

### 9.1 优点

- 导航、卡片、表格、徽标体系统一；
- 主色 `#1F4E79` 稳定；
- 无明显错位、遮挡、中文乱码；
- 18 张截图 1280×780，可用于报告。

### 9.2 问题

| 问题 | 表现 |
| --- | --- |
| 视觉层次弱 | 大面积白底 + 细边框，卡片之间差不多 |
| 图表太小 | 雷达图、柱状图占页面很小，周围留白多 |
| 文字太密 | 竞争力、简历诊断大段文字 |
| 缺少图标 | 侧边栏、KPI、按钮基本没有图标 |
| 状态设计弱 | hover/focus/loading/empty 不够精致 |
| 颜色默认 | 蓝灰 + 橙色柱状图，像默认 JavaFX |
| 组件复用少 | 手写 HBox/VBox，视觉不一致 |
| 字体跨平台 | 只写死 Microsoft YaHei |

---

## 10. 参考 skill 的正确用法

| Skill | 借鉴 | 不直接用 |
| --- | --- | --- |
| Impeccable | critique/audit、避免 AI slop（紫蓝渐变、嵌套卡片、小灰字、emoji 图标） | Web 组件/CLI |
| Oil UI | 0→1 设计、3 方向对比、`DESIGN.md` 治理、截图复刻 | HTML/CSS 页面 |
| UI Skills | baseline、motion、accessibility 检查清单 | Web 组件 |

> JavaFX CSS 不是 Web CSS：没有 CSS 变量/flex/grid，很多 Web 组件不能直接复制。要手动转成 JavaFX `Region`/`HBox`/`VBox`/`GridPane` + `-fx-*` 样式。

---

## 11. 设计方向

**专业深蓝 + 青绿点缀 + 数据仪表盘**。

### 11.1 色板

```text
背景      #F6F8FB
卡片      #FFFFFF
主色      #1F4E79
强调      #0E7C86
文字主    #1F2D3D
文字次    #64748B
边框      #E2E8F0
成功      #16A34A
警告      #D97706
危险      #DC2626
```

### 11.2 字体

```css
.root {
    -fx-font-family: "Noto Sans SC", "Source Han Sans SC", "Microsoft YaHei", "SansSerif";
    -fx-font-size: 15px;
}
```

字号：

```text
页面标题 22–24
卡片标题 16–17
正文 14–15
辅助 12–13
KPI 数字 28–32
```

### 11.3 间距/圆角/阴影

```text
页面边距 24
卡片内边距 16–20
卡片间距 14–16
圆角 12
阴影 轻微，仅卡片/浮层
```

---

## 12. 组件库

新增 `ui/component`：

```text
StatCard        // 图标 + 数值 + 标签 + 趋势
SectionHeader   // 标题 + 副标题 + 右侧操作
EmptyState      // 图标 + 说明 + 按钮
Badge           // 高匹配/中匹配/待提升/状态
DataBar         // 六维分数条、竞争度进度
Toast           // 成功/失败轻提示
Icon            // Ikonli/SVG/简单字形
```

### 12.1 StatCard

```text
┌─────────────────────┐
│ [icon]  推荐运行次数  │
│ 2                    │
│ 较昨日 +1            │
└─────────────────────┘
```

### 12.2 SectionHeader

```text
最近推荐                [查看全部]
算法版本 v2.0 · 候选 10
```

### 12.3 EmptyState

```text
[图标]
还没有推荐结果
点击「生成推荐」开始
[生成推荐]
```

### 12.4 Badge

```text
高匹配 / 良好匹配 / 中等匹配 / 待提升
```

### 12.5 DataBar

```text
技能匹配   39.9 / 45   [##########----]
意向       19.0 / 20   [############--]
```

---

## 13. 页面级改造

### 13.1 登录页

**当前：** 居中卡片，功能可用，视觉平淡。

**改法：**

```text
┌──────────────────────────────────────────────┐
│ 左侧品牌区（深蓝渐变/抽象图形）  右侧表单卡片 │
│ SkillMatch                              登录 │
│ 学生能力画像与人岗智能匹配平台          账号 │
│                                        密码 │
│                                           登录│
│ 演示账号提示（弱化）                        注册│
└──────────────────────────────────────────────┘
```

- 左侧品牌区用 CSS 渐变 + 简单几何图形，不用大图；
- 右侧表单卡片；
- 演示账号提示放底部小字；
- 输入框 focus 有明显边框。

### 13.2 首页

**当前：** KPI 行 + 最近推荐 + 学习路径。

**改法：**

- KPI 改成 `StatCard`（图标 + 数值 + 标签）；
- 最近推荐表加匹配徽标/分数条；
- 学习路径改成时间线/步骤卡；
- 快捷入口加图标。

### 13.3 数据看板

**当前：** 图表小、空白多、文字密。

**改法：**

- 图表宽度 50/50，高度 320–360；
- KPI 卡加图标/颜色；
- 图表加数值标签/图例；
- 说明文字放卡片底部，不要大段；
- 学生明细表加斑马纹/徽标。

### 13.4 岗位列表

**当前：** 筛选栏 + 表格 + 分页。

**改法：**

- 筛选栏放卡片内；
- 表格行高 44；
- 薪资/城市/匹配等级用徽标；
- 空状态用 `EmptyState`；
- 分页按钮样式统一。

### 13.5 岗位详情

**当前：** 岗位信息 + 竞争卡片。

**改法：**

- Tab：`岗位信息` / `竞争分析`；
- 竞争指数用仪表盘/大数字 + 进度条；
- 匹配候选人/覆盖率/排名用 3 个 `StatCard`；
- 热门技能用 chips；
- 建议用卡片列表。

### 13.6 推荐列表

**当前：** 表格 + 分数。

**改法：**

- 分数用大数字 + 徽标；
- 置信度用小进度条；
- 岗位卡片化或表格增强；
- 空状态用 `EmptyState`。

### 13.7 匹配详情

**当前：** KPI + 五维文字 + 优势/差距表。

**改法：**

- 五维分数条（DataBar）；
- 优势/差距用标签卡片；
- 反事实建议放醒目卡片；
- 图谱路径（如果 v3）用时间线。

### 13.8 学习路径

**当前：** 表格/步骤。

**改法：**

- 时间线：圆点 + 竖线 + 步骤卡；
- 每步：技能 + 资源 + 预计时长 + 完成复选框；
- 进度条放顶部。

### 13.9 AI 助手

**当前：** 表单 + 建议列表。

**改法：**

- 对话式卡片；
- fallback 徽标更明显；
- 建议分组：优势/差距/学习计划/面试题/简历建议；
- 免责声明放底部。

### 13.10 简历诊断

**当前：** 雷达小、文字密、改写示例被截断。

**改法：**

- 顶部 hero：总分大字 + 等级 + 六维雷达（大）；
- 六维横向条；
- 缺失关键词 chips；
- 建议 3–5 条卡片；
- 改写示例左右对照（原句/改写）；
- 历史记录折叠。

### 13.11 竞争力分析

**当前：** 雷达小、文字密、项目质量 0.00 bug。

**改法：**

- 左雷达（大）+ 右六维条；
- 优势/提升/建议三张卡片；
- 样本量/模拟标注放底部；
- 修复项目质量 0.00。

### 13.12 岗位管理/用户管理

**当前：** 表格 + 按钮。

**改法：**

- 状态徽标；
- 行操作按钮；
- 筛选栏；
- 空状态；
- 分页（可选）。

---

## 14. CSS 代码示例

### 14.1 设计 token

JavaFX CSS 没有 Web 变量，但可以用 `looked-up-colors`：

```css
.root {
    -fx-font-family: "Noto Sans SC", "Microsoft YaHei", "SansSerif";
    -fx-font-size: 15px;
    -fx-text-fill: #1F2D3D;
    -fx-background-color: #F6F8FB;

    -color-bg: #F6F8FB;
    -color-surface: #FFFFFF;
    -color-primary: #1F4E79;
    -color-accent: #0E7C86;
    -color-text: #1F2D3D;
    -color-muted: #64748B;
    -color-border: #E2E8F0;
    -color-success: #16A34A;
    -color-warning: #D97706;
    -color-danger: #DC2626;
}
```

### 14.2 卡片

```css
.card {
    -fx-background-color: -color-surface;
    -fx-background-radius: 12;
    -fx-border-color: -color-border;
    -fx-border-radius: 12;
    -fx-padding: 18;
    -fx-spacing: 12;
    -fx-effect: dropshadow(gaussian, rgba(15, 23, 42, 0.06), 12, 0.04, 0, 4);
}
```

### 14.3 按钮

```css
.btn-primary {
    -fx-background-color: -color-primary;
    -fx-text-fill: white;
    -fx-background-radius: 8;
    -fx-padding: 9 20 9 20;
    -fx-font-weight: bold;
    -fx-cursor: hand;
}

.btn-primary:hover {
    -fx-background-color: derive(-color-primary, 10%);
}

.btn-primary:pressed {
    -fx-background-color: derive(-color-primary, -10%);
}
```

### 14.4 表格

```css
.table .column-header,
.table .filler {
    -fx-background-color: #EEF2F8;
}

.table .table-row-cell {
    -fx-cell-size: 44;
    -fx-background-color: white;
}

.table .table-row-cell:odd {
    -fx-background-color: #FAFBFD;
}

.table .table-row-cell:hover {
    -fx-background-color: #F1F5F9;
}

.table .table-row-cell:selected {
    -fx-background-color: #E8F1FD;
}
```

### 14.5 KPI 卡

```css
.kpi-card {
    -fx-background-color: white;
    -fx-background-radius: 12;
    -fx-border-color: #E2E8F0;
    -fx-border-radius: 12;
    -fx-padding: 16;
    -fx-spacing: 6;
    -fx-pref-width: 210;
}

.kpi-value {
    -fx-font-size: 30px;
    -fx-font-weight: bold;
    -fx-text-fill: #1F4E79;
}
```

### 14.6 徽标

```css
.match-badge {
    -fx-padding: 4 12 4 12;
    -fx-background-radius: 999;
    -fx-font-size: 12px;
    -fx-font-weight: bold;
}

.match-high { -fx-background-color: #E6F7EE; -fx-text-fill: #1E8E4E; }
.match-good { -fx-background-color: #E8F1FD; -fx-text-fill: #1F6FD6; }
.match-medium { -fx-background-color: #FFF6E0; -fx-text-fill: #9A7B00; }
.match-low { -fx-background-color: #FDEBEB; -fx-text-fill: #C0392B; }
```

### 14.7 空状态

```css
.empty-state {
    -fx-alignment: center;
    -fx-spacing: 10;
    -fx-padding: 48 16 48 16;
    -fx-background-color: white;
    -fx-background-radius: 12;
    -fx-border-color: dashed #C4CFDB;
    -fx-border-radius: 12;
}

.empty-state .title {
    -fx-font-size: 16px;
    -fx-font-weight: bold;
    -fx-text-fill: #1F2D3D;
}

.empty-state .desc {
    -fx-text-fill: #64748B;
}
```

---

## 15. UI 实施步骤

### 阶段 1：CSS + 组件级 polish（0.5–1 天，低风险）

1. 新增 `docs/DESIGN.md`：色板、字体、间距、组件规范；
2. 改 `app.css`：设计 token、字体、卡片、按钮、表格、徽标、空状态；
3. 新增 `StatCard`、`SectionHeader`、`EmptyState`、`Badge`、`DataBar`；
4. 先改 4 个页面：
   - Dashboard
   - Competitiveness
   - ResumeAnalysis
   - JobDetail
5. 重新跑 `ScreenshotHarness`，对比截图；
6. 不改业务逻辑、不改数据库、不改测试。

### 阶段 2：页面级重排（1–2 天，中风险）

- 登录页左右分栏；
- 竞争力页雷达 + 六维条 + 三卡片；
- 简历诊断页 hero + 雷达 + 建议卡片；
- 岗位详情 Tab + 竞争度仪表盘；
- 学习路径时间线。

### 阶段 3：可选（0.5 天）

- 深色模式；
- 更多动画；
- 自定义图标包；
- 响应式布局。

---

## 16. UI 验收标准

- [ ] 18 张截图全部重新生成，1280×780；
- [ ] 无文字溢出/遮挡；
- [ ] 中文字体正常；
- [ ] 对比度 ≥ 4.5:1；
- [ ] 键盘 Tab 可用；
- [ ] 按钮 hover/focus 明显；
- [ ] 空状态/错误状态可读；
- [ ] 图表不拥挤；
- [ ] 页面风格统一；
- [ ] 报告/PPT 截图同步更新。

---

# 第五部分：时间表与执行计划

## 17. 时间表（12-11 → 12-28）

| 日期 | 任务 | 负责 | 产出 |
| --- | --- | --- | --- |
| 12-11 | 修 D-01/D-02/D-03/D-04；文档数字统一 | 叶铎盛 | P0 代码/文档 |
| 12-12 | 修 D-05/D-06；审计与 AI 用量页面；四件套核验 | 张豪 + 叶铎盛 | F-01 + 交付核验 |
| 12-13 | v2.1：反事实解释 + MMR | 叶铎盛 | 代码 + 测试 |
| 12-14 | v2.1：缺口惩罚（可选）+ EV-03 | 叶铎盛 | eval-report-v3 |
| 12-15 | UI 阶段 1：CSS + 组件 | 张豪 | 新 CSS/组件 |
| 12-16 | UI 阶段 1：4 个页面 + 截图 | 张豪 | 18 张截图 |
| 12-17 | 简历导出 Markdown/HTML | 张豪 | F-03 |
| 12-18 | 报告/PPT 更新；PDF/源码包 | 张豪 + 叶铎盛 | 四件套 |
| 12-19 | 全流程演练 | 两人 | 演示脚本 |
| 12-20 | 缓冲/修 bug | 两人 | 稳定版 |
| 12-21 | 最终检查 | 两人 | 可提交版 |
| 12-22 | 上传优学院 | 两人 | 提交完成 |

> 如果 12-18 核心还没稳，砍掉 v2.1 的缺口惩罚和 UI 阶段 2，只保留反事实 + UI 阶段 1。

---

## 18. 分工建议

| 成员 | 任务 |
| --- | --- |
| 叶铎盛 | D-01/D-02/D-07、v2.1、EV-03、run.bat/run.sh |
| 张豪 | 文档统一、审计页面、UI 阶段 1、简历导出、报告/PPT |
| 共同 | 四件套核验、全流程演练、最终上传 |

---

## 19. 完成定义（DoD）

### 代码

- [ ] D-01/D-02/D-03/D-07 修复；
- [ ] 371 例测试全绿（或新增后全绿）；
- [ ] v2.1 不改变 Top-1；
- [ ] v3/v4 未实现部分不在报告中写成已实现；
- [ ] 审计页面可用；
- [ ] 简历导出可用。

### UI

- [ ] 18 张截图更新；
- [ ] 4 个重点页面重排；
- [ ] 对比度/字体/溢出检查；
- [ ] 报告/PPT 截图同步。

### 交付

- [ ] Word/PDF/PPT/源码包齐全；
- [ ] 两位组员各自一套；
- [ ] 命名“学号+姓名”；
- [ ] 每位同学上传优学院；
- [ ] 源码包无 `.env`/`target/`/`.m2/`；
- [ ] 报告数字与代码一致。

---

## 20. 风险与应对

| 风险 | 影响 | 应对 |
| --- | --- | --- |
| UI 改坏 | 演示翻车 | 只改 CSS/组件，保留旧 CSS 备份；截图对比 |
| v2.1 改变 Top-1 | 黄金数字漂移 | 特征开关默认关闭；EV-03 验证后再开 |
| v3/v4 时间不够 | 做不完 | 只保留设计；不写已实现 |
| 四件套不在仓库 | 缺考 | 立即核验本地/优学院 |
| 文档数字不一致 | 报告扣分 | 统一 23 表/371 例/18 图 |
| 审计页面拖进度 | R2 不闭合 | 最小实现：只读表格 |
| 字体跨平台 | Linux 显示差 | 加 Noto Sans SC fallback |

---

## 21. 最终建议

### 如果只剩 3 天

1. 修 D-01/D-02/D-03；
2. 统一文档数字；
3. 核验四件套；
4. 重新截图/导出 PDF/PPT；
5. 上传。

### 如果有 7 天

1. 上面 3 天；
2. v2.1 反事实 + MMR；
3. UI 阶段 1；
4. 简历导出。

### 如果有 14 天

1. 上面 7 天；
2. v3 最小闭环（可选）；
3. UI 阶段 2；
4. 更完整评估。

### 不要做

- 完整 v4 LTR；
- 前后端分离；
- PDF/DOCX 上传；
- 真实支付；
- 真实招聘数据；
- 微服务。

---

## 22. 一句话结论

> **代码已经从“能跑”到“能演示”，现在最缺的不是更多功能，而是“收口”：修 6 个 P0 缺陷、统一文档、核验四件套、做 v2.1 低风险增强、UI 阶段 1 polish。**  
> **v3 可选，v4 保留为设计；不要在报告里写成已实现。**  
> **先保证能交，再谈加分。**

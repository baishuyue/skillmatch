# SkillMatch 上线前最终验收评审(PM 层)

评审日期:2026-12-11

> **P9 后状态(2026-12-11 夜)**:本报告为评审当时的快照。其中「审计查询页面未实现(P2)」已由 P9 F-01 落地为管理员「审计与 AI 用量」页(GAP-11 已关闭);GAP-23 登录锁定大小写绕过已由 P9 D-07 修复并有回归用例;测试基线由 371 升至 484。其余事实(评审范围、提交号、交付物大小)仍为当时口径。
方式:只读。未修改任何仓库或交付物文件,未 push,未运行 maven 或任何测试。

评审范围
- 代码:C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch,基线 94b5277 → HEAD 152beb503c305f1208271b67ae507743048d912f(34 个提交,git ls-files 262 个文件,工作区干净)。
- 交付物:C:\Users\30828\Desktop\测试\java-final-handoff\deliverables\ 下 SkillMatch-期末报告.docx(2,217,309 B)、SkillMatch-期末报告.pdf(2,230,130 B,20 页)、SkillMatch-期末汇报.pptx(1,104,019 B,12 页)、SkillMatch-源代码.zip(2,096,690 B,309 项)、README-交付说明.md。
- 事实源:skillmatch\docs\pipeline\eval-report-v2.md、skillmatch\docs\implementation-notes.md、测试基线 371。测试与覆盖率数字读自既有产物 target\surefire-reports(40 份 XML,04:35:40–48)与 target\site\jacoco\jacoco.csv(04:35:51),均晚于 HEAD 提交时间 04:30:04,工作区干净,可认定对应 HEAD。

---

## 一、总评

结论:有条件通过(阻断 0 项;重要 4 项;其中整改项 R1 是前置裁决项,未裁决前不建议上传)。

通过面
- 测试基线完全对得上:371 = 182 + 40 + 37 + 14 + 98,F=0/E=0/S=0。逐类 surefire 计数与 git 注解增量两路独立复算,分桶一致。
- 覆盖率、EV-01、EV-02、黄金用例、置信度、表/页面/Service/DAO 数量、种子口径、各算法权重与阈值,逐一与事实源文档或代码常量一致(见第三节,33 项中 29 项一致或基本一致;4 项不一致的都是过期、口径或无依据的表述,没有方向性错误)。
- PDF 正文与 docx 逐字符一致;docx 内嵌 18 张截图与仓库 docs/screenshots 逐一同字节;源码包内容齐全且不含 .env。
- 文字层红线全部通过:三份文档“公司”0 次,无密钥与口令,无真实个人数据,无“击败 xx%”类宣称,v4 只作为设计出现。
- 不足段对 TestFX 缺失、看板筛选不做、无服务端分页、v4 记为设计未实现的陈述属实。

不放行的原因
1. 红线“公司”二字在图片层出现。18 张截图中 5 张肉眼可见(报告图 4-4、4-6、4-7、4-8、4-13,即 PDF 第 8、9、9、10、12 页),PPT 第 10 页的 2 张缩略图同源。文字层为 0。按“出现即 FAIL”的字面口径本项不达标;按立规本意(不泄露企业信息、行文不写“公司”)可解释为虚构用人单位的列头。需要 PM 裁决。
2. 报告与 PPT 把未实现的功能写成已有:“管理员可查看审计日志与 AI 用量”。实际没有任何审计日志或 AI 用量查看页面,不足段也没有披露。
3. 可运行性描述与脚本实际行为不符:run.bat 没有 JDK 回退链,便携 JDK/Maven 在仓库之外、不在源码包里。
4. 源码包内 README.md 状态块过期且自相矛盾(335 例、“提交材料尚未完成”、“当前交付状态不符合作业要求”、已修复的 P0 仍列为缺陷)。
5. “300 余个方法入口”没有依据(实测约 112–140 个)。

整改项(上线前必须完成)
- R1 [前置裁决] 截图内的“公司”,二选一。
  (a) 豁免:在 README-交付说明.md 记录裁决理由(截图内“公司”是岗位库列头,用人单位全为虚构),维持现状。
  (b) 修正:改 UI 列头与搜索占位符(HomePage、JobListPage、RecommendationPage、JobAdminPage、InterestPage、HistoryPage)以及 J01 岗位描述文案,重跑 ScreenshotHarness,重嵌报告图 4-4/4-6/4-7/4-8/4-13,重导 PDF,重生成 PPT 第 10 页。
- R2 删除“可查看审计日志与 AI 用量”(报告第 4 页需求⑫、第 18 页;PPT 第 5 页),改为“敏感操作写审计日志,查询页面为 P2、未实现”;不足段补上这一项,并把“无服务端分页(GAP-11)”的编号改正。
- R3 更正 run 脚本与 tools/ 的表述(报告第 17、18 页、表 4-1;README-交付说明.md 第 50 行)。
- R4 更新源码包内 README.md 状态块(335 → 371,v1.0 → v2.0,删去“提交材料尚未完成”“P0 缺陷”“不符合作业要求”),提交后重新 git archive 导出 zip。
- R5 删除“300 余个方法入口”。
- R6 R2、R3、R5 改动 docx 后重新导出 PDF、重生成 PPT,并复核文字层“公司”仍为 0。
- 次要项(第二节 2.3)建议顺手处理,不阻断上线。

---

## 二、代码 diff 抽查发现

### 2.1 阻断
未发现。代码 diff 本身没有发现会导致数据错误、权限越权、口令或密钥泄露、测试结论失真的缺陷。下面 4 项“重要”都是交付物表述与代码事实不符。

### 2.2 重要

I-1 把未实现的功能写成已有:管理员“查看审计日志与 AI 用量”
- 位置:报告 PDF 第 18 页“管理员完成岗位与字典管理、用户管理,并可查看审计日志与 AI 用量”;第 4 页需求⑫“用户账号管理与审计日志(管理员)”;PPT 第 5 页“审计日志与 AI 用量查看”。
- 事实:
  - ui 包里 AuditLogDao 与 LlmLogDao 只在 C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\src\main\java\com\dgut\skillmatch\ui\AppContext.java(第 84–85、135–136、301、305 行)被声明、构造和暴露,没有任何页面读取。
  - src\main\java\com\dgut\skillmatch\ui\UserAdminPage.java 第 26 行注释写明“审计日志标签不在本页”。
  - C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\docs\implementation-notes.md 第 89 行:“GAP-11 | E.20 审计标签不在用户管理页内展示(显式不做)”。
  - C:\Users\30828\Desktop\测试\java-final-handoff\docs\technical-design.md 第 409 行 FR-18 把审计查询页面定为 P2。
  - 审计的“写入”已实现(audit_logs、llm_logs 两表及写入点),缺的只是“查看”。
- 影响:触碰“不把未做的事写成已做”的要求。答辩时被要求打开审计日志页面会直接暴露。
- 整改:见 R2。

I-2 可运行性与环境描述与脚本实际行为不符
- 位置:报告 PDF 第 17 页“run.sh/run.bat 对 Java 与 Maven 均带回退链(项目内便携版优先,其次 JAVA_HOME 与系统 PATH)”;第 18 页“构建使用便携版 JDK 21 与 Maven 3.9.9(随项目 tools/ 目录,不依赖系统环境)”;表 4-1“便携版随项目目录”“阿里云镜像预热”;README-交付说明.md 第 50 行“fat jar 也可 java -jar target/*.jar”;源码包内 README.md 第 130 行“run.sh / run.bat … JDK/Maven 回退链”。
- 事实:
  - C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\run.bat 第 20–24 行:找不到 ..\tools\jdk-21\bin\java.exe 就 exit /b 1,没有 JAVA_HOME 或 PATH 回退。Maven 只回退到 mvnw.cmd(第 27–34 行)。完整回退链只在 run.sh 里。
  - tools\ 是仓库的同级目录(run.bat 第 12 行 TOOLS=%~dp0..\tools),不在源码包内(zip 中 tools 目录 0 项)。源码包也没有 target\,fat jar 要先 mvn package 才存在。
  - “阿里云镜像预热”是开发机 ~/.m2 的状态(README.md 第 55 行),不是交付内容。
- 影响:评阅人解压后按报告描述在 Windows 上直接运行 run.bat 会失败。
- 整改:见 R3。

I-3 源码包内 README.md 状态块过期且自相矛盾
- 位置:C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\README.md 第 21–30、48 行(随 git archive 进入 SkillMatch-源代码.zip)。
- 事实:
  - 第 23 行“mvn test 335 例全绿”,第 29 行“335 例全绿(273 基线 + 三件套 62)”,第 48 行“全量 mvn test 335 例全绿”;第 30 行又写“常规 mvn test 371 例全绿”。同一文件 335 与 371 并存。
  - 第 24 行“推荐 v1.0 已跑通”。实际交付引擎是 v2.0。
  - 第 25 行“提交材料尚未完成:Word/PDF/PPT/源码包待补”。四件已齐。
  - 第 26 行“P0 缺陷:密码首尾空格、置信度经历完整度、GUI 未验收、报告材料未完成”。前两项已在 P8-A 修复,GUI 已走查,材料已完成。
  - 第 28 行“当前交付状态不符合作业要求”。
- 影响:README 是评阅人打开源码包看到的第一份文件。
- 整改:见 R4。

I-4 无依据的量化表述
- 位置:报告 PDF 第 17 页“13 个服务 300 余个方法入口不做零散判断,统一走权限矩阵”。
- 事实:service 包 13 个类、3081 行;方法声明约 112–140 个(含构造器与 record 约 140,纯业务方法约 112,其中 public 约 82);权限检查调用点 76 处。三份事实源都没有“300 余个”。
- 整改:见 R5,建议改为“13 个服务的入口统一经 AccessService 校验(76 处调用点)”。

### 2.3 次要

代码层
- C-1 登录锁定计数可以被大小写变体绕过(代码阅读结论,未动态验证)。
  - C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\src\main\java\com\dgut\skillmatch\service\AuthService.java 第 54–61 行用输入原样的用户名作计数键(safe() 第 110–112 行只做 trim)。
  - C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\src\main\java\com\dgut\skillmatch\repository\UserDao.java 第 38 行按 “WHERE username = ?” 查库。
  - C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\db\schema.sql 第 80–95 行 users 表排序规则是 utf8mb4_0900_ai_ci,比较不区分大小写。
  - 结果:“student01”“Student01”“STUDENT01”登录同一个账号,却各算各的 5 次。报告第 17 页“连续失败 5 次锁定该用户名 5 分钟”在这种输入下不成立。建议改用查库返回的规范用户名作键。
- C-2 C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\src\main\java\com\dgut\skillmatch\service\JobCompetitionService.java 第 88–129 行 analyze() 在服务层没有校验岗位为 PUBLISHED,登录后直接按 jobId 聚合。UI 路径有 JobService.getJobDetail(第 76 行)拦截,实际不可达,属于纵深防御缺口。
- C-3 C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\src\main\java\com\dgut\skillmatch\service\JobService.java 对类别(第 229 行)和技能(第 252 行)有“不存在”前置校验,对专业没有(第 107、134 行直接 jobMajorDao.replaceAll)。传不存在的专业 id 会得到外键系统错误而不是明确提示。仅管理员路径。
- C-4 C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\src\main\java\com\dgut\skillmatch\competition\PeerPool.java 第 47–59 行对专业字典取随机元素,没有空字典保护。种子数据保证非空,字典被清空后会抛异常。

交付物表述与代码事实不符
- D-1 报告 PDF 第 6 页“23 张表…覆盖用户/会话、…”,PPT 第 7 页“用户与安全域:users / sessions / 审计日志”。23 张表里没有 sessions 表,会话是进程内对象。
- D-2 报告 PDF 第 20 页“无服务端分页(GAP-11)”。GAP-11 实际是“审计标签不在用户管理页内展示”(implementation-notes.md 第 89 行),分页不属于 GAP-11。分页本身确实未做(截图 04 为客户端分页“第 1 / 1 页”),陈述属实,只是编号错标。
- D-3 报告 PDF 第 7 页“AiAdviceValidator 在请求送出前进行校验”,第 19 页“个人身份信息永不进入外部请求”;PPT 第 9 页“AiAdviceValidator:姓名 / 学号 / 手机号 / 邮箱一律不进入提示词”,第 12 页“个人信息永不外发”。
  - 校验器实际作用于模型输出:C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\src\main\java\com\dgut\skillmatch\llm\LlmService.java 第 169 行 validate(completion.content(), personalTokens)。
  - 提示词一侧靠模板不取身份字段来保证,机制是“不拼入”,不是“送出前校验”。
  - 学生自由提问会原文拼入提示词(LlmService.java 第 444–448 行),只靠页面提示和 500 字上限约束(AiAssistantPage.java 第 231 行)。“一律”“永不”表述过强。
- D-4 报告 PDF 第 3 页“权限代码 0-8 级”。代码和设计文档里都没有这种分级,实际是“角色 × 操作(READ / GENERATE / EDIT)”。同页“越权访问一律拒绝并可审计”:C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\src\main\java\com\dgut\skillmatch\service\AccessService.java 只抛 AUTH-00x 异常,不写审计。
- D-5 报告 PDF 第 4 页“功能需求共 12 条(FR-01..FR-12)”。技术设计是 FR-01..FR-19,而且报告自列的 12 条与设计的前 12 条并不一一对应(报告⑫是“用户账号管理与审计日志”,设计 FR-12 是“学习路径”)。来源是 skillmatch\docs\report-skeleton.md 第 33 行的骨架提示。
- D-6 报告 PDF 第 6 页“李四由不可达高值修正为 1.000”语义不通。实际情况(v1.0 → v2.0):李四 0.800 → 1.000,赵六 0.725 → 0.925,王五 0.443 不变,张三 1.000 不变(skillmatch\docs\algorithm-design.md 第 82–92 行)。方向正确。
- D-7 UI 文案写“4-6 步”(LearningPathPage.java 第 39 行、MatchDetailPage.java 第 238 行,截图 08 可见),实现是固定 4 步(LearningPathService.java 第 70–71 行 MIN_STEPS=4,implementation-notes.md GAP-16)。报告写“固定 4 步”是对的,错在 UI 文案。

### 2.4 备注

- 覆盖率门限没有进构建。C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\pom.xml 第 147–170 行 JaCoCo 只配置了 prepare-agent 与 report,没有 check 规则。“门限 ≥80% / ≥60%”是人工比对,不是构建强制。数值本身达标。
- 岗位竞争度岗位间区分度弱。截图 17、18 里 J01 与 J09 的匹配候选人 50 / 123、平均必需技能覆盖率 50%、最高候选人覆盖率 100% 三项完全相同,只有技能稀缺度和薪资不同(指数 61.6 与 61.0)。报告没有宣称区分度,属设计质量提示。
- 综合竞争力页面沿用匹配等级文案:截图 15 显示“综合竞争力 73.5(良好匹配)”。
- C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\src\main\java\com\dgut\skillmatch\service\CompetitivenessService.java 第 121–133 行:非学生操作者先写 COMPETITIVENESS_ACCESS 审计,再校验参数存在性。无效参数也会留一条审计,可接受。
- ScreenshotHarness 类名不带 Test 后缀,不计入常规 mvn test 的 371 例。target\surefire-reports 里另有一份 04:11:48 的单独报告(1 例),直接对目录求和会得到 372。不是缺陷。
- 竞争度的三个实测数在文档里没有登记。61.6、0.94、“4 / 124”在整个仓库的文本文件(docs、src、测试)和交接目录 docs 中检索都是 0 命中。唯一依据是运行截图 17;测试只断言了覆盖率 8/8.5 与 rankTotal=124(P8dQaAdversarialServiceTest.java 第 294、337 行)。implementation-notes.md 第 71 行只登记了种子 20261211 与 120 名同伴。PM 给出的事实源定位对这三个数不成立,建议在 implementation-notes 补一行(含 J09 = 61.0)。
- 演示口令(Admin@123 / Advisor@123 / Student@123)在源码包内 5 个文件出现 20 处:README.md 第 84–86 行、docs\implementation-notes.md 第 95 行、DataSeeder.java 第 18–19 行、ScreenshotHarness.java、docs\code-review-2026-12-10.md。这是种子演示账号的公开口令,评阅人需要它才能登录,不属于“真实口令”;真实 DB 口令不在包内。
- 源码包内含内部流水线文档。skillmatch\docs\pipeline\delivery-plan.md(第 3、14–19、37–39、93、163、176 行)、p8-requirements.md(第 4 行)、acceptance-review.md(第 200、214 行)出现“Claude”“Sonnet 子代理”“Opus”“企业流水线”等字样。不在本次红线清单内,但评阅人翻阅源码包会看到开发过程由 AI 子代理流水线完成,是否随包提交请 PM 与学生本人决定。
- “公司”在源码包内有 32 个文件 92 处(UI 文案、seed SQL、docs、测试数据)。技术设计 §0(第 72 行)的红线原文把“源码、报告、PPT、截图和压缩包”都列入了范围,PM 本次只查 docx/pptx/pdf。范围是否扩大,与 R1 是同一个裁决。
- 文档属性:docx 作者“Randy Chuang”、最后修改者“chuan chen”(模板遗留),PDF 作者随 docx;PPTX 最后修改者“Steve Canny”(python-pptx 默认值)。无害,介意可在导出前清理。
- 分工表是模板遗留(报告第 20 页,含繁体提示“若單人報告此表請刪除”和 5 行空表)。README-交付说明.md 第 3 项已提示填写或删除。
- 封面学期与日期:“2025~2026 第一学期”与“26 年 12 月”并排。README-交付说明.md 第 4 行写班级为 24 计算机 1、2 班,截止 2026-12-28,按日期推算学期应为 2026~2027 第一学期;学号前缀 2022433080 与 24 级班级的对应关系也请本人核对。该文件第 1、7 项已列为手工项。

---

## 三、交付物一致性

### 3.1 数字核对表

| # | 数字或事实 | 交付物值(位置) | 事实源值 | 一致？ |
|---|---|---|---|---|
| 1 | 测试用例总数 | 371(报告表 4-2、PPT 第 11 页) | 40 份 surefire 报告合计 371,F=0/E=0/S=0;PM 日志同 | 一致 |
| 2 | 分项用例数 | 182 + 40 + 37 + 14 + 98 | 逐类 surefire 计数加 git 注解增量复算:182 / 40 / 37 / 14 / 98(98 = 三件套 62 + QA 36) | 一致 |
| 3 | MatchEngine 行覆盖 | 96.7% | jacoco.csv 96.7% | 一致 |
| 4 | service 包行覆盖 | 83.7% | 83.7% | 一致 |
| 5 | 非 UI 业务码 | 80.1% | 80.1% | 一致 |
| 6 | 推荐包 | 96.6% | 96.6% | 一致 |
| 7 | resume / competition | 96.9% / 100% | 96.9% / 100% | 一致 |
| 8 | EV-01 | P@3 0.333、P@5 0.200、MRR 1.000,与关键词基线持平 | docs\eval-report.md 同 | 一致 |
| 9 | EV-02 四方法 | P@3 均 0.667,P@5 均 0.400;MRR 0.900 / 1.000 / 1.000 / 1.000;nDCG@5 0.966 / 1.000 / 1.000 / 1.000;高命中 — / — / 0.400 / 0.400;S5 关键词 MRR 0.500 | eval-report-v2.md 第 47–77 行 | 一致 |
| 10 | EV-02 规模与相关系数 | 30 组(5×6),r = 0.956 | 30 组,r = 0.956(第 85 行) | 一致 |
| 11 | 黄金 Top-1 | 张三 J01 91.3,李四 J03 83.2,王五 J01 52.0,赵六 J04 81.2 | 第 92–95 行 | 一致 |
| 12 | 置信度 | 1.000 / 1.000 / 0.443 / 0.925 | 第 92–95 行 | 一致 |
| 13 | 数据表数 | 23 | db\schema.sql 中 CREATE TABLE 23 处 | 一致(“用户/会话”表述不符,见 D-1) |
| 14 | 功能页面 | 21 | ui 包 22 个 *Page.java,含抽象基类 Page,实页 21 | 一致 |
| 15 | Service / DAO | 13 / 22 | 13 / 22 | 一致 |
| 16 | 种子 | 70 技能(11 分类),13 岗位(10 / 2 / 1),6 账号 | db\seed.sql 同 | 一致 |
| 17 | 推荐公式 | 技能 45×(0.75×必需 + 0.25×优先);五维 45 / 20 / 15 / 10 / 10;Top-N 默认 20 | MatchEngine.java 第 35、105–112 行;AppConfig.java 第 93–94 行 | 一致 |
| 18 | 简历六维权重 | 20 / 25 / 20 / 15 / 10 / 10;关键词 0.7 / 0.3 | ResumeScorer.java 第 75、70 行 | 一致 |
| 19 | 竞争力权重 | 0.35 / 0.20 / 0.15 / 0.15 / 0.10 / 0.05 | CompetitivenessCalculator.java 第 21–26 行 | 一致 |
| 20 | 竞争指数 | 权重 30 / 25 / 20 / 15 / 10;匹配阈值 0.6;分档 40 / 70 | JobCompetitionCalculator.java 第 22–36 行 | 一致 |
| 21 | 合成同伴 | 种子 20261211L,120 名;124 = 123 + 本人 | PeerPool.java 第 20、23 行;implementation-notes.md 第 71 行 | 一致 |
| 22 | 张三对 J01 竞争度 | 覆盖 0.94,排名 4 / 124,指数 61.6(中竞争) | 截图 17 相同;测试断言 8 / 8.5 与 rankTotal = 124 | 与截图一致;文档未登记这三个数(见 2.4) |
| 23 | 口令与锁定 | 8–64 位且含字母和数字;5 次锁 5 分钟 | ValidationUtils.java 第 15、38 行;AuthService.java 第 34 行 | 一致(大小写变体问题见 C-1) |
| 24 | LLM | 默认关闭;超时默认 8 秒 | AppConfig.java 第 86 行 | 一致 |
| 25 | 性能 | 推荐 <1s,详情 <200ms,首屏 <500ms | qa-report.md ST-12 PASS(计时断言) | 一致 |
| 26 | fat jar 大小 | 约 16.2 MB | 17,085,572 B,约 16.3 MiB | 基本一致(差 0.1,P8-C/D 后产物略增) |
| 27 | 截图 | 18 张,图 4-3 至 4-20 | docs\screenshots 18 个 PNG;docx 内嵌 18 张同字节 | 一致 |
| 28 | 图数 | “23 图”(README-交付说明.md 第 13 行) | docx 媒体 22 个(1 校徽 + 3 示意图 + 18 截图) | 不一致,差 1;该文件不上传 |
| 29 | 提交与源码包 | 34 个提交,HEAD 152beb5,309 项,约 2.1 MB | git 与 zip 实测相同(262 文件 + 47 目录) | 一致 |
| 30 | 页数 | PDF 20 页,PPT 12 页 | 20 / 12 | 一致 |
| 31 | 测试总数(源码包内 README.md) | 335(第 23、29、48 行) | 371 | 不一致(见 I-3) |
| 32 | 服务方法入口 | “300 余个” | 约 112–140 | 不一致(见 I-4) |
| 33 | 功能需求条数 | “12 条(FR-01..FR-12)” | 技术设计 FR-01..FR-19 | 编号口径不一致(见 D-5) |

合计 33 项:一致 27 项(#13 带表述注),基本一致 1 项(#26),与截图一致但文档未登记 1 项(#22),不一致 4 项(#28、#31、#32、#33)。不一致的 4 项里没有方向性错误,都是过期、口径或无依据的表述。

### 3.2 结构一致性

- PDF 正文与 docx 逐字符一致。去掉页眉、页脚、页码和空白后 9,815 字符,唯一差异是本次提取使用的表格分隔符。PDF 有 22 个图片对象,与 docx 的 22 个媒体文件数一致。PDF 元数据生成时间 04:41:24,晚于 docx 修改时间 04:40。
- docx 内嵌的 18 张截图与 docs\screenshots 的 18 个 PNG 按 SHA-1 逐一相同。另外 3 个 PNG 是示意图(图 3-1、4-1、4-2),1 个 JPG 是校徽。
- PPT 第 10 页 8 张缩略图与 01、04、06、07、14、15、17、10 号截图同字节。PPT 无备注页,无图表对象。
- 源码包与 git archive HEAD 一致,309 项。

---

## 四、红线与合规

| # | 红线或合规项 | 结论 | 证据 |
|---|---|---|---|
| 1 | “公司”二字 0 次(docx / pptx / pdf) | 文字层 PASS;图片层待裁决,按字面口径为 FAIL | 文字层:docx 全部 XML 部件(含 header1、footer1、docProps、customXml)、PDF 文本层、PPTX 全部 XML,“公司”均为 0 次。图片层:18 张截图全部目视,5 张可见,明细见下。 |
| 2 | 无 API key、无真实口令 | PASS | docx / pdf / pptx 中 sk- 形式 0 处、API key 赋值 0 处、演示口令(Admin@123 等)0 处。zip 无 .env,只有 .env.example(占位值)。docs\code-review-2026-12-10.md 第 51–52、731 行的 review_app_pw 是 QA 一次性口令,在真实 .env 中按关键字计数为 0(只计数,未读取内容)。 |
| 3 | 无真实个人数据 | PASS | 演示账号张三、李四、王五、赵六、李老师,用人单位全为虚构。截图 13 的示例简历是张三、13800138000、zhangsan@example.com、441900200401011234(顺序号),都是合成值。 |
| 4 | 三件套“模拟 / 课程演示”口径 | PASS | 报告第 5 页“演示数据全部为虚构数据”,三件套小节开头“均为‘模拟数据·免费·课程演示’口径”,第五章多处“模拟同伴”,数字均标注模拟;PPT 第 5、7、11、12 页;截图 13–18 页面都带“模拟”字样。 |
| 5 | 无“击败 xx% 真实求职者” | PASS | 三份交付物中“击败”“真实求职者”均为 0 次。用语是“超过 X% 的模拟同伴”。 |
| 6 | 封面“某某某”与页眉“XXX_某某某” | 照办,未作为缺陷 | 无。 |
| 7 | 不足段如实 | 部分不达标 | 属实:TestFX 缺失、看板筛选不做(GAP-10)、无服务端分页、v4 记为设计未实现、GAP-18 至 GAP-22。不实:正文宣称“可查看审计日志与 AI 用量”,不足段未披露(I-1);“无服务端分页(GAP-11)”编号错标(D-2)。 |
| 8 | v4 LTR 只作为设计 | PASS | 报告第 20 页“将 v4 记为设计阶段方案,未做代码实现”;PPT 第 12 页“v4 LTR 记为设计未实现”;src\main 中没有 LTR、Pairwise、MMR 代码;docs\algorithm-design-v4.md 在源码包内。 |
| 9 | 源码包内容 | PASS | 309 项。含 db\seed.sql、docs\algorithm-design-v4.md、docs\screenshots 18 个 PNG、resume 包 10 个和 competition 包 5 个 java 文件。无 .env,无 target\。 |

红线 1 图片层明细(截图均在 C:\Users\30828\Desktop\测试\java-final-handoff\skillmatch\docs\screenshots\)
- 02-home.png:最近一次推荐表的列头“公司”。对应报告图 4-4,PDF 第 8 页。
- 04-jobs.png:岗位库列头“公司”,搜索框占位“岗位名称 / 公司 / 关键词”。对应图 4-6,PDF 第 9 页。PPT 第 10 页“岗位列表”缩略图。
- 05-job-detail.png:岗位描述正文“参与公司核心业务系统的后端开发…”。对应图 4-7,PDF 第 9 页。
- 06-recommendation.png:推荐表和收藏意向表两个列头“公司”。对应图 4-8,PDF 第 10 页。PPT 第 10 页“智能推荐”缩略图。
- 11-job-admin.png:岗位列表列头“公司”,占位“岗位名称 / 公司 / 城市关键词”。对应图 4-13,PDF 第 12 页。
- 其余 13 张(01、03、07、08、09、10、12、13、14、15、16、17、18)未见“公司”。画面里的用人单位名称(星图科技、智测实验室等)是虚构名,不含这两个字。

裁决参考
- 立规原文:C:\Users\30828\Desktop\测试\java-final-handoff\docs\technical-design.md 第 72 行“不泄露密码、密钥和公司信息…不写进源码、报告、PPT、截图和压缩包”;skillmatch\docs\report-skeleton.md 第 6 行“报告/PPT/文档不出现‘公司’字样”。
- 可豁免的理由:本意是不泄露企业信息、行文不写“公司”;截图里是岗位库的通用列头,没有真实企业。
- 不可豁免的理由:PM 的验收口径是“出现即 FAIL”,而这 5 张图里的字肉眼可读(图 4-4 列头字号很大)。
- 修正成本:改约 6 个页面的列头与占位符字符串、1 条种子岗位描述,重跑截图、重嵌图、重导出。测试数据里的“公司”字样不需要动。

---

## 五、评审局限

已做
- 通读或抽读:run.bat 全文、run.sh、MatchEngine 前 135 行、AuthService 登录与锁定、AccessService、JobCompetitionService.analyze、CompetitivenessService.analyze、ResumeAnalysisService.delete、LearningPathService.generateFromLatest、JobService 校验点、PeerPool、LlmService 提示词拼装、AiAdviceValidator、ResumeScorer 权重、两个 competition 计算器常量、pom.xml、docker-compose.yml、README.md 全文。
- surefire 40 份 XML 逐类求和;jacoco.csv 按包重算;用 git 注解增量复算 182 / 40 / 37 / 14 / 98 分桶。
- docx、pdf、pptx、zip 全部解包核对;PDF 与 docx 逐字符比对;18 张截图全部目视。
- 三份交付物全部文本层的关键字检索。

未做
- 没有运行 maven 或任何测试。371、F/E/S、覆盖率都来自 04:35 的既有产物,没有重跑。
- PDF 只做了文本层比对和图片计数,没有逐页目视排版。图 3-1、4-1、4-2 和 PPT 第 6、8 页的示意图是图片,其中的文字没有提取核对。PPT 的版式(溢出、遮挡)没有目视,依赖 PM 之前的目视结论。
- 截图里的“公司”是目视判定,没有做 OCR。PPT 缩略图缩小到约 1/6,文字是否可辨没有放大确认。
- 代码 diff 是抽查。src\main 共 159 个 java 文件,除上面列出的约 24 个(多数只读了相关片段)外,其余约 135 个没有逐行通读;43 个测试文件只核对了数量归属和个别断言。
- C-1 是代码阅读结论,没有连库动态验证。排序规则行为依据 schema 的 utf8mb4_0900_ai_ci 推断。
- 分桶数以新增 @Test 注解所在提交为准,之后被移动或改名的用例按最终所在类计。
- 没有评估算法设计本身的质量,也没有核实报告第一、二章和 PPT 第 2、3 页引用的政策文件与文献是否真实存在(未联网)。
- 封面学期、日期、学号属于学生本人信息与模板字段,只作了提示,没有作为缺陷。

中间产物(均在仓库和交付目录之外,以 python -I 运行)
- 脚本:C:\Users\30828\AppData\Local\Temp\claude\review-scripts\
- 输出:C:\Users\30828\AppData\Local\Temp\claude\review-out\

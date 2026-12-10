# P8 需求与执行计划（2026-12-10）

> 依据：用户推送的 6 个提交（d9a3402..94b5277）——`code-review-2026-12-10.md`、`algorithm-design.md`(v2.0)、`algorithm-design-v3.md`、`algorithm-design-v4.md`、`advanced-features.md`、`optimization-plan.md`、`assignment-compliance.md`。
> 本文件把上述文档转为 P8 阶段需求与验收标准；P8 走企业流水线：PM（本文件）→ 开发（Sonnet，实现+自测）→ QA（Sonnet，全量+暴力测试）→ PM 验收 → 评审（Opus/Fable）→ 提交推送 → 交付物更新。

## 0. 当前状态核查（2026-12-10 PM 核实）

| 优化计划项 | 状态 | 依据 |
| --- | --- | --- |
| P0-4 报告/PDF/PPT/源码包 | **已完成** | `../deliverables/` 四件套已产出并验证（Word 55 段、9 页 PDF 全项校验、12 页 PPT 抽样质检、zip 235 项无 .env/target）。P8-F 阶段按功能升级刷新 |
| P1-8 报告骨架"五维"写错 | **已完成** | d9a3402 提交已改正 `report-skeleton.md`（技能 45/意向 20/背景 15/经历 10/潜力 10） |
| 基线测试 | **222 全绿** | PM 本机实测（MySQL 3307 运行中，JAVA_HOME=tools/jdk-21） |
| P0-3 截图 | 未做 | 仓库无 docs/screenshots/ |
| P0-1/P0-2 及 v2.0 各项 | 未做 | 代码未改 |

## 1. 阶段划分与依赖

| 阶段 | 内容 | 依赖 |
| --- | --- | --- |
| **P8-A v2.0 安全基线** | P0-1 密码空格、P0-2 置信度、项目质量分档、空画像 BIZ-007、技能归一化、算法版本 2.0、Ev02 30 组评估 | 无 |
| **P8-B 可运行性与加固** | P1-1 run.sh 回退、P1-2 shade fat jar、P1-3 docker-compose、P1-4 登录锁定+密码复杂度、P1-5 FK 前置校验、P1-6 grade/bio 长度校验 | P8-A（同改 AuthService/Service 层，防冲突） |
| **P8-C GUI 截图** | P0-3：12 张关键页面截图 → docs/screenshots/ + 图像质检 | P8-A/B 完成后（截最终版界面） |
| **P8-D 高级功能三件套** | P1-11：简历诊断（PII 脱敏）/竞争力分析/岗位竞争度，按 advanced-features.md | P8-B |
| **P8-E v4 LTR** | P1-12：35 维特征+合成数据+Pairwise LR+校准+MMR+v3/v2 降级，按 algorithm-design-v4.md | P8-D（时间允许才做；不做则以 v2/v3/v2 为准，v4 记为设计） |
| **P8-F 交付物刷新** | 报告/PPT 内容更新（v2.0 数字、新功能章节、截图插入）→ 重新导出四件套 → 质检 → 推送 GitHub | P8-C/D/E 全部落定后 |

## 2. P8-A 验收标准（v2.0，规格=algorithm-design.md §4/§6.3/§6.5）

1. `mvn test` 全绿（222 + 新增；0 失败 0 错误 0 跳过，数据库不可达即失败不静默跳过）。
2. 黄金用例（Ev01 口径）：张三 J01 91.3 HIGH / 李四 J03 83.2 GOOD **置信度 1.000** / 王五 J01 52.0 LOW / 赵六 J04 81.2 GOOD **置信度 0.925**——**Top-1 总分与 v1.0 完全一致**。
3. P0-1：注册密码含首尾空格被拒绝（ValidationUtils 提示）；注册/登录对密码统一不 trim；`" abc12345 "` 不再产生不可登录账号。
4. P0-2：`experienceCompleteness` 改为"项目或实习至少一类"；新增"有项目无实习"测试。
5. 项目质量分按 §4.4 分档（完整≥2→2 / 完整=1→1.5 / 仅不完整→1 / 无→0），四个边界测试；4 名演示学生总分不变。
6. 空画像（无技能、无项目、无实习、无偏好）→ `BIZ-007`"请先完善画像"；只有技能或只有项目 → 允许生成。
7. 技能归一化（SpringBoot→spring boot、Vue.js→vue、Node.js）只影响项目相关性判断，不改技能分；SkillNormalizerTest ≥6 例。
8. `recommendation.algorithm_version=2.0`：新推荐 run 写 2.0，历史 1.0 保留。
9. Ev02EvaluationTest：30 组标注样本（标注规则 §5.2），输出四基线对比（关键词/等权覆盖率/v1.0/v2.0）+ P@3/P@5/MRR/nDCG@5/高命中率 + 置信度-画像完整度相关系数，落盘 `docs/pipeline/eval-report-v2.md`；不设硬阈值、不宣称真实招聘效果。
10. `recommendation` 包行覆盖 ≥90%、MatchEngine ≥95%（JaCoCo）。
11. 不改五维权重；不改任何 .env / 安全红线；提交信息规范（中文，格式同 P1-P7）。

## 3. P8-B 验收标准

1. P1-1：新 clone 场景——`run.sh` 回退顺序 tools/jdk-21 → JAVA_HOME → 系统 java；Maven 回退 tools/maven → `sh ./mvnw`（不要求执行位）；错误提示清晰。
2. P1-2：`mvn package` 产出可 `java -jar` 运行的 fat jar（shade，含 Main-Class 与 JavaFX 模块依赖），README 同步说明。
3. P1-3：`docker-compose.yml`（mysql:8.4，127.0.0.1:3307，db/init 挂载，口令走 ${SKILLMATCH_DB_*}，数据卷项目内 .docker/）；README 写明用法；本机无 Docker 则标注"需 Docker 环境，未在本机验证"。
4. P1-4：登录连续失败 5 次锁定 5 分钟（内存计数即可，明确说明重启失效）；密码复杂度：字母+数字，8-64 位；注册/改密路径全覆盖测试；GAP-02/GAP-17 关闭。
5. P1-5：`savePreference`（preferredCategoryId）与 `createJob`（技能 id）传不存在 id → 友好 `ValidationException`（不落"系统繁忙"）。
6. P1-6：`grade` ≤20、`bio` ≤1000 超长 → `ValidationException`。
7. 全部测试绿；报告数字口径表（implementation-notes）同步更新。

## 4. P8-C 验收标准（截图）

1. `docs/screenshots/` 12 张：01-login … 12-user-admin（清单=optimization-plan B1）。
2. 只截应用窗口；不含任务栏/桌面/聊天软件/个人真实信息。
3. 每张能看清核心内容（分辨率 ≥1280×720，PNG）。
4. QA 用图像识别抽验 ≥4 张：页面正确、无报错弹窗、中文渲染正常。
5. 发现 UI 缺陷登记 implementation-notes（能修则修，不能修记 GAP）。

## 5. P8-D 验收标准（高级功能，规格=advanced-features.md）

1. 简历诊断：ResumeParser+PiiRedactor+ResumeScorer+ResumeSuggestionBuilder+ResumeAnalysisPage；PII（手机/邮箱/身份证/姓名/学号）脱敏有测试；六维评分+建议有测试。
2. 竞争力分析：PeerPool（演示+合成同伴）+CompetitivenessCalculator+页面；百分位/雷达有测试。
3. 岗位竞争度：JobCompetitionCalculator + JobDetailPage 竞争分析标签；测试。
4. 全部标注"免费/演示数据/课程 Demo"，无任何收费暗示。
5. 测试全绿；新增页面计入页面清单（报告数字同步）。

## 6. P8-E 验收标准（v4 LTR，规格=algorithm-design-v4.md）

1. 35 维特征 schema + 合成数据 + Pairwise LR 训练 + 校准 + MMR 重排。
2. v4 不可用/未训练时自动降级 v2（不破坏现有 222+ 测试）。
3. 离线评估：10k 合成 + 30 组真实标注对比报告。
4. 明确"合成数据、课程级实现、非生产系统"；报告以实测口径写。
5. 若评估不理想：默认走 v2，v4 作为实验性增强展示（计划 §1.1 执行策略 4）。

## 7. P8-F 交付物刷新（最终阶段）

1. reportgen.py/pptgen.py 内容更新：v2.0 数字（李四 1.000/赵六 0.925）、算法版本 2.0、高级功能章节、v4（若做）、12 张截图插入、Ev02 对比表、测试总数更新。
2. 重新导出四件套（docx/pdf/pptx/zip）+ 全项质检（无"公司"、无占位残留、页数、数字与代码一致）。
3. `git archive HEAD` 重打源码包；GitHub 推送全部 P8 提交。
4. 更新 `README-交付说明.md` 手工项清单。

## 8. 红线（全程有效）

- 口令/API Key 只在 .env / 环境变量；不打印、不提交、不进报告/PPT/截图。
- 只用项目自带 127.0.0.1:3307 实例；不启动/停止/修改系统 MySQL80/wamp 服务；datadir 独立。
- 破坏性 DB 操作只允许在 skillmatch / skillmatch_test（SELECT DATABASE() 守卫）。
- 报告/PPT/文档不出现"公司"字样；环境一律写个人笔记本。
- LLM 默认关闭；姓名/学号/手机号/邮箱不入 prompt；llm_logs 不记原文。
- 不写没实现的功能（合规检查 §4.2 写法规则）。
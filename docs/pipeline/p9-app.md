# P9 应用开发部门交付报告(feat/app,2026-12-11)

> 检出:`.worktrees/app`(分支 `feat/app`,基点 e0ba564 = main)。
> 范围:缺陷 D-01/02/03/07/08 + 功能 F-01/F-03/F-04/F-06 + 「公司→用人单位」文案统一。
> 本地提交不推送;测试库 `SKILLMATCH_TEST_DB=skillmatch_test_app`(本工作树专用)。
> 环境备注:会话 shell 中出现的 `NoDefaultCurrentDirectoryInExePath` 环境变量是沙箱产物,
> 不来自本仓库,对构建/测试无影响。

## 1. 结论速览

| 项 | 结果 |
| --- | --- |
| 提交 | 12 个本地提交(不 push),逐个可编译、相关测试绿 |
| 全量 `mvn test` | **Tests run: 400, Failures: 0, Errors: 0, Skipped: 0(BUILD SUCCESS)** |
| 用例增量 | 基线 371 → 400(+5 缺陷回归 + 24 功能用例) |
| 新表 | `job_alerts`(23 → 24 张表,幂等补建) |
| 新页面/路由 | `audit-usage`(审计与 AI 用量)、`job-alerts`(我的订阅)、`resume-export`(简历导出) |
| 新审计动作 | 审计页: AUDIT_LOG_VIEW / AUDIT_LOG_EXPORT / LLM_USAGE_VIEW / LLM_USAGE_EXPORT;订阅: JOB_ALERT_SAVE / JOB_ALERT_TOGGLE / JOB_ALERT_CANCEL;导出: JOB_LIST_EXPORT / RECOMMENDATION_EXPORT / RESUME_EXPORT |
| 推荐算法 | 未动(RecommendationService/recommendation 包/MatchEngine/app.properties 的 recommendation.* 均未改) |
| LLM | 未接真实 API(`llm.enabled` 默认 false,未动) |

## 2. 提交清单(时间序,全部已在 feat/app)

| 提交 | 说明 |
| --- | --- |
| 0ee05d8 | fix(d-01) 简历诊断删除权限归属按 student_id 判定,管理员代发记录学生本人可删 |
| a60360d | fix(d-02) 竞争力「项目质量」完整项目口径与匹配引擎统一(role+techStack+description 全非空) |
| df68446 | fix(d-03,d-08) run.bat JDK 回退链(tools\jdk-21→JAVA_HOME→PATH),run.sh Maven 统一经 sh 调用 |
| 0c2a3f3 | fix(d-07) 登录锁定键改用数据库规范用户名,大小写变体共享失败计数 |
| 507f6f9 | feat(f-06) CsvExporter 导出工具(UTF-8 BOM、公式注入防护、RFC 4180 转义) |
| 0b4f7cc | feat(f-01) 管理员「审计与 AI 用量」页(查询/筛选/分页/导出) |
| 867c76b | feat(f-04) 岗位订阅——job_alerts 表 + 服务(幂等保存/提醒计数/越权防护/审计) |
| a4648b2 | feat(f-04) 岗位订阅界面——岗位库「保存为订阅」+ 我的订阅页 + 首页提醒卡 |
| d3b96bf | feat(f-06) 岗位库/推荐历史导出 CSV 接线 |
| 7f6c4c9 | feat(f-03) 简历导出服务(画像取数 + Markdown/HTML 渲染) |
| c08a3f4 | feat(f-03) 简历导出页(目标岗位选择 + 格式切换 + 预览 + 保存) |
| d9d63b0 | chore(文案) 「公司」→「用人单位」口径统一(种子描述 + 校验提示) |

## 3. 缺陷修复(4 个提交,5 条回归用例)

| 编号 | 修复内容 | 主要文件 | 回归用例 |
| --- | --- | --- | --- |
| D-01 (0ee05d8) | 简历诊断删除的归属按 `student_id` 判定:管理员代发记录(user_id=管理员,student_id=学生)学生本人可删;非本人非管理员 → AUTH-005 | service/ResumeAnalysisService.java | service/ResumeAnalysisServiceTest(AdminDeleteOwnsByStudentId,+1) |
| D-02 (a60360d) | 竞争力「项目质量」的完整项目口径与匹配引擎统一:role、techStack、description 三者全非空才算完整(此前只看 description) | competition/CompetitivenessCalculator.java、service/CompetitivenessService.java | service/CompetitivenessServiceTest(+1) |
| D-03+D-08 (df68446) | run.bat 按 `tools\jdk-21 → JAVA_HOME → PATH` 回退链找 JDK(避免机器 PATH 上的错版 JDK);run.sh 统一经 `sh` 调用 Maven | run.bat、run.sh | util/RunScriptsTest(+2) |
| D-07 (0c2a3f3) | 登录锁定的计数键改用数据库返回的规范用户名,`User`/`user` 大小写变体共享失败计数(防绕过锁定) | service/AuthService.java | service/AuthServiceCoverageTest(+1) |

说明:run.bat **故意不做 `java -version` 版本检查**——回退链已保证 tools\jdk-21 优先,而 `java -version` 的输出随 locale/版本变化,脚本内难以稳定断言;RunScriptsTest 对脚本内容的静态断言即按此口径。

## 4. 功能交付(逐项)

### F-01 审计与 AI 用量管理页(管理员)

- **做什么**:管理员可查审计日志(`audit_logs`)与 AI 用量(`llm_logs`),按动作/用户/时间范围筛选、分页,并导出当前筛选结果 CSV;每次导出写一条导出审计。
- **文件**:
  - 新增 `ui/AuditAdminPage.java`(Tabs:审计日志 / AI 用量;管理员导航 `audit-usage`)
  - 新增 `service/AuditQueryService.java`(动作字典/用户过滤/分页/`EXPORT_MAX_ROWS = 1000` 上限)
  - 新增 `service/ExportAuditService.java`(导出审计统一入口 `logExport`,只做登录校验+落审计;数据访问权限由前置取数服务校验)
  - 新增 `ui/FileSaver.java`(两步走:FX 线程 FileChooser → 后台线程写文件)
  - `repository/AuditLogDao.java`(listPage/listDistinctActions)、`repository/LlmLogDao.java`(listPage/dailyUsage/usageByUser)
- **审计**:查看也留痕——`AUDIT_LOG_VIEW` / `LLM_USAGE_VIEW`(审计页自身不留盲区);导出 → `AUDIT_LOG_EXPORT` / `LLM_USAGE_EXPORT`。
- **验证**:`AuditQueryServiceTest` 7 例全绿(权限:学生/老师访问与导出均 AUTH-004 / 分页与操作人带出 / 筛选(操作人/动作/时间范围半开区间)/ 空列表 / AI 用量三种聚合 / 查看留痕 AUDIT_LOG_VIEW、LLM_USAGE_VIEW / 导出留痕:按当前筛选返回行(上限 1000)+ 写导出审计)。

### F-06 CSV 导出(工具 + 岗位库 + 推荐历史)

- **做什么**:通用 CSV 导出工具;岗位库按当前筛选导出已发布岗位;推荐历史导出某次运行 Top-N 结果。
- **文件**:
  - 507f6f9:新增 `util/CsvExporter.java`(UTF-8 BOM、OWASP 公式注入防护 `=`/`+`/`-`/`@`/Tab 前缀、RFC 4180 引号转义)
  - d3b96bf:`ui/JobListPage.java` 搜索栏「导出 CSV」(全部登录角色;按当前筛选导出前 `EXPORT_MAX_ROWS = 1000` 条;命中超上限时提示「命中 N 条,仅导出前 X 条」);`ui/HistoryPage.java` 历次推荐结果卡「导出结果 CSV」(导出当前选中运行;未选运行时提示先选择)
- **审计**:`JOB_LIST_EXPORT`(detail 记筛选条件/命中数/上限)、`RECOMMENDATION_EXPORT`(entity=该次运行 id)。
- **验证**:`CsvExporterTest` 5 例全绿(BOM + CRLF 行分隔 + 尾随 CRLF 的整表结构 / BOM 字节序列 `EF BB BF` / 公式注入防护(`=` `+` `-` `@` Tab CR 前置单引号)/ RFC 4180 转义(逗号/双引号/换行)/ 防护与包裹叠加(`=` 开头且含逗号));两页接线复用既有取数服务(权限口径不变),导出留痕走 `ExportAuditService.logExport`(`AuditQueryServiceTest` 已覆盖该路径)。
- **限制**:导出上限 1000 条(与审计/AI 用量导出同口径)。

### F-04 岗位订阅 / 新岗位提醒

- **做什么**:学生在岗位库把当前筛选保存为订阅(同条件幂等,不重复建行);发布满足条件的新岗位时,首页提醒卡显示条数,点行按该条件回岗位库;「我的订阅」页可启用/停用/取消订阅。
- **文件**:
  - 867c76b:`db/schema.sql` 新增 `job_alerts` 表 + 派生 SQL(`db/init/01-schema.sql`、`src/main/resources/sql/schema.sql`,经 `scripts/sync-sql.sh`);幂等补建脚本 `src/main/resources/sql/job_alerts.sql`(老库直接执行);`database/SchemaInitializer.java`(23→24 表);`model/JobAlert.java`、`repository/JobAlertDao.java`、`service/JobAlertService.java`;`model/RemotePreference.java` **纯追加** 两个转换器(`fromWorkMode`/`toWorkMode`,原枚举值与文案未动);`DbFixture.java`(wipeInside 增 `job_alerts` 清理,按 user_id 直挂——防止只建用户不建档案的用例残留孤儿行)
  - a4648b2:`ui/JobListPage.java`(「保存为订阅」按钮 + 条件预填构造器)、`ui/JobAlertPage.java`(新页,导航 `job-alerts`)、`ui/HomePage.java`(启用中订阅的提醒卡,仅 STUDENT 角色)、`AppContext.java`/`Navigator.java`/`MainLayoutController.java` 接线
- **匹配口径**:类别相等;城市相等(空=不限);月薪区间重叠;用工 = 订阅值或 `BOTH`;远程偏好非 ANY 时要求办公方式相等;且 `published_at >= 订阅创建时间` 且 `PUBLISHED`;停用的订阅不计数。
- **审计**:`JOB_ALERT_SAVE` / `JOB_ALERT_TOGGLE` / `JOB_ALERT_CANCEL`(detail 记条件与操作者,不含敏感字段)。
- **验证**:`JobAlertServiceTest` 6 例全绿(同条件幂等(含停用后再存)/新岗位计数只算发布晚于订阅且全条件命中/停用不计数/他人订阅不可见不可改(AUTH-005)非学生 AUTH-004/非法输入(薪资倒挂、城市 1 字、类别不存在)/三动作审计差值断言)。

### F-03 简历导出(Markdown / HTML)

- **做什么**:把学生画像(基本信息/技能/项目/实习/证书/求职偏好)渲染成 Markdown 或 HTML 简历;可选目标岗位(最近一次推荐 Top-N)按岗位要求技能排序;预览 + 保存文件。
- **文件**:
  - 7f6c4c9:`service/ResumeExportService.java`(`load` 取数 + `toMarkdown`/`toHtml` 纯计算渲染)+ `ResumeExportServiceTest`
  - c08a3f4:`ui/ResumeExportPage.java`(目标岗位下拉(「不指定(按求职偏好)」+ 最近推荐 Top-N)/格式 Markdown|HTML/只读预览 TextArea/隐私提示/保存按钮;导航 `resume-export`)+ AppContext/Navigator/MainLayoutController 接线
- **隐私口径**:仅学生本人(非学生 AUTH-004);不写学号;手机/邮箱不在画像数据模型里(bio 属用户主动填写内容按原文导出);页面常驻提示「导出文件含个人信息,请妥善保管」;HTML 动态文本全量 XHTML 转义。
- **审计**:`RESUME_EXPORT`(detail 记格式/目标岗位 id);目标岗位在保存时重取并重新校验(下架岗位 → ValidationException)。
- **验证**:`ResumeExportServiceTest` 6 例全绿(Markdown 结构与画像一致(含岗位要求技能排前断言、不含学号)/HTML 可 `javax.xml` DocumentBuilder 解析且转义生效/空画像只剩骨架/目标岗位缺失或未发布/非学生 AUTH-004/无目标岗位时意向回落偏好类别)。
- **限制**:文件写入失败 → 弹「导出失败」对话框(try/catch,不中断),该路径是 JavaFX 无头不可测,无自动化用例;「纯文本」格式未做(计划里的可选项);PDF 未做(HTML 可浏览器打印)。

### 文案统一「公司」→「用人单位」(d9d63b0)

- `db/seed.sql` J01/J03/J06 描述「参与公司…」→「参与用人单位…」(3 处,`sync-sql.sh` 派生文件同步,校验三文件均已无「参与公司」)。
- `JobService.validateJob` / `StudentService.saveExperience` 长度校验字段名「公司名称」→「用人单位名称」(提示语为用户可见文案,按项目口径)。
- 伴随断言更新 4 处(JobServiceCrudLifecycleTest、ServiceFixRegressionTest、BrutalInputIntegrationTest ×2)——行为按需求改变(提示文案),断言同步,三套件全绿(10+7+7)。
- UI 页面既有文案(表格列头/表单标签等)归 UI 部门;**本部门新增的用户可见文案**(全部 CSV 列头、页面提示)均按「用人单位」口径。

## 5. 给 PM 的合并提示(与 main/其他部门的共享文件)

以下文件在 feat/app 有改动,合并到 main 或与其他部门分支合流时需要重点核对(多为「追加式」改动,冲突时建议按下表口径手工合并):

| 共享文件 | 本分支改动 | 合并建议 |
| --- | --- | --- |
| `db/schema.sql` + 派生 `db/init/01-schema.sql`、`src/main/resources/sql/schema.sql` | 新增 `job_alerts` 表(追加在文件末尾 + DROP 列表一行) | 若其他部门也加了表,保留双方段落;合并后重跑 `scripts/sync-sql.sh` 并核对派生文件 |
| `database/SchemaInitializer.java` | 追加 `job_alerts` 幂等补建分支 | 同上,保双方 if 分支 |
| `src/test/java/.../DbFixture.java` | wipeInside 追加 job_alerts 按 user_id 清理行 | 保双方清理行 |
| `ui/AppContext.java` | 新增 jobAlertDao/jobAlertService/resumeExportService 装配与 getter | 均为追加式,保双方 |
| `ui/Navigator.java` | 新增 `jobs(AlertConditions)` 重载、`jobAlerts()`、`resumeExport()`、`auditUsage()` | 追加式,保双方 |
| `ui/MainLayoutController.java` | STUDENT 分支新增「我的订阅」「简历导出」导航;ADMIN 分支新增「审计与 AI 用量」 | 若 UI 部门重排导航,保留新入口(三个 nav 键:job-alerts/resume-export/audit-usage) |
| `model/RemotePreference.java` | **纯追加** `fromWorkMode`/`toWorkMode` 两个转换器(原枚举序/文案/fromDb 未动) | 算法/UI 部门若也改此文件,以「保留原值 + 保留新增方法」为准 |
| `ui/JobListPage.java`、`ui/HistoryPage.java`、`ui/HomePage.java` | 追加式:导出/订阅按钮、提醒卡、条件预填构造器 | UI 部门若重写这些页,新按钮与提醒卡逻辑需保留 |
| `service/JobService.java`、`service/StudentService.java` | 各一行校验字段名文案 | 单行,直接取任一侧均为同一文案 |
| `db/seed.sql` + 派生 | 3 处描述文案 | 合并后重跑 `sync-sql.sh` |
| `run.bat`、`run.sh` | JDK 回退链 / sh 调用 | 若有别的部门动脚本,保回退链 |

## 6. UI 部门接口(新页面与待设计系统覆盖的页面)

- **新增页面类**(均用现有 `UI.*`/`Card`/`Tables.*` 辅助、未做视觉重设计):
  - `ui/AuditAdminPage.java` —— 管理员「审计与 AI 用量」(Tabs 两页 + 工具条筛选 + 表格 + 导出按钮)
  - `ui/JobAlertPage.java` —— 学生「我的订阅」(表格 + 启用停用/取消订阅工具条)
  - `ui/ResumeExportPage.java` —— 学生「简历导出」(工具条 + 只读 TextArea 预览 + 保存)
- **新增导航键**:`audit-usage`(管理员)、`job-alerts`(学生)、`resume-export`(学生);Navigator 方法 `auditUsage()`/`jobAlerts()`/`resumeExport()`/`jobs(AlertConditions)`。
- **既有页新增的可见元素**:`JobListPage` 搜索栏「保存为订阅」「导出 CSV」;`HistoryPage` 结果卡工具条「导出结果 CSV」;`HomePage` 订阅提醒卡(启用中的订阅才显示)。均为 `btn-ghost`/`muted` 现有样式。
- 若 UI 部门铺设计系统,上述三张新页与三处既有页新增元素需同步套用。

## 7. 未做 / 已知限制(诚实口径)

1. **run.bat 无 `java -version` 检查**——故意:D-03/D-08 回退链已保证 JDK 21 优先,版本输出随 locale/版本变化难稳定断言;`RunScriptsTest` 按回退链口径静态断言。
2. **登录锁定计数仍是进程内内存口径**(既有课程范围设计):单进程内大小写变体共享计数(D-07),跨进程/重启不共享;未引入跨进程存储。
3. **F-06 导出上限 1000 条**(与审计导出同口径 `EXPORT_MAX_ROWS`),超限汇总提示。
4. **F-03 文件写入失败路径无自动化用例**(JavaFX 无头不可测);代码路径为 try/catch → 「导出失败」对话框。
5. **首页提醒卡每次加载都会对每条启用订阅执行 `countNewMatches`**——学生订阅数预期个位数,当前规模无感;若未来订阅量变大可加缓存/定时。
6. **F-01 审计页「导出」按钮对超上限结果只截断不告警逐行**——提示文案已说明命中数与导出数。
7. PDF 导出未做(F-03 规格为可选项,HTML 可浏览器打印为 PDF)。

## 8. 验证口径(全部真实运行输出)

- 全量:`mvn test`(JAVA_HOME=tools/jdk-21,`SKILLMATCH_TEST_DB=skillmatch_test_app`,MySQL 127.0.0.1:3307)→ **Tests run: 400, Failures: 0, Errors: 0, Skipped: 0,BUILD SUCCESS**。
- 分支新用例:`CsvExporterTest` 5、`AuditQueryServiceTest` 7、`JobAlertServiceTest` 6、`ResumeExportServiceTest` 6(4 类合计 24,均 0 失败 0 错误);缺陷回归 5 例含于上面全量数。
- 文案提交影响面复跑:`JobServiceCrudLifecycleTest` 10、`ServiceFixRegressionTest` 7、`BrutalInputIntegrationTest` 7,全绿。
- `Ev01/Ev02EvaluationTest` 造成的 `docs/pipeline/eval-report*.md` 日期漂移已在全量跑后 `git checkout --` 还原,未提交。
- 工作树最终状态:clean(git status 无未提交内容)。
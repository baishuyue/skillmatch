# SkillMatch 夜间交付方案(PM 计划 v1.1)

- 制定:2026-12-10 深夜,产品经理 = 主会话(Claude,全程推进)
- 授权:用户(张豪)已授权全权自主推进 + GitHub 版本管理;夜间不向用户提问
- 硬期限:2026-12-28 23:59;今晚目标:把 G1→G7 中可自动化的部分全部走完
- 权威依据:`skillmatch-handoff-20261209/docs/technical-design.md`(v1.4,下称"技术设计")。
  本文件与其冲突时,以技术设计为准,并立即向 PM 报告冲突。

## 1. 角色与流程(标准交付)

| 阶段 | 角色 | 执行者 | 模型 | 产出 |
| --- | --- | --- | --- | --- |
| P0 | 产品经理 | 主会话 | — | 本文件 + acceptance-cases.md |
| P1 | 方案评审委员会 | 子代理 | Fable | 方案评审意见(通过/条件通过/不通过 + 缺口) |
| P2 | 开发部门(学生端 UI / 管理端 UI / 测试开发) | 子代理 | Sonnet | 页面代码 + 测试代码 + 各自自测报告 |
| P3 | 构建与基础设施 | 主会话 | — | JDK/Maven 便携化、run 脚本、本地 MySQL 3307、mvn compile/test |
| P4 | 测试部门(执行) | 子代理 | Sonnet | QA 报告(功能/暴力/评估结果 + 缺陷登记) |
| P5 | 产品经理验收 | 主会话 | — | 验收结论 + 缺陷修复指派 |
| P6 | 验收评审 | 子代理 | Opus | 最终验收评审意见 |
| P7 | 文档与交付 | 主会话 | — | 文档改写、截图、Git 提交/推送 |

流程:P0 → P1 → (P2 ∥ P3) → 构建绿(G3)→ P4 → P5 →(缺陷修复循环)→ P6 → P7。
P4 发现的缺陷回流给开发部门修复(由 PM 指派),复测通过后重新提交 P5。

## 2. 现状盘点(2026-12-10 深夜)

### 2.1 已完成(主会话多轮核验)
- 数据层:schema.sql / seed.sql / db/init/(01-03)、ConnectionManager(HikariCP)、TransactionManager、SchemaInitializer、DataSeeder(PBKDF2)
- 分层代码:model 全量(枚举/实体/record)、repository(DAO 全量)、service(Auth/Access/Student/Job/JobInterest/Recommendation/LearningPath/Dictionary/User/Dashboard/Llm)、llm(LlmService/LlmAdvice/AiTask/LocalFallbackLlmClient/AiAdviceValidator)、exception、util(ValidationUtils/JsonUtils/SqlScriptRunner/JdbcTimes)、config(AppConfig/DbConfig/LlmConfig)
- UI 基座:AppContext、SessionManager、Navigator(全路由)、MainLayoutController、ViewLoader、Page、UI、Tables(含 badgeColumn)、Card、app.css
- 页面 12:E.1 登录、E.2 注册、E.3 首页、E.4 画像、E.5 技能、E.6 项目、E.7 实习、E.8 证书、E.10 岗位列表、E.11 岗位详情、E.12 智能推荐(顶部表格部分)
- 服务层 5 处权限条件笔误已修复(AccessService/JobInterestService/JobService 共 5 处 `!=` 判定,详见 implementation-notes 待补清单)

### 2.2 待实现(部门分配)
| 部门 | 模型 | 任务 |
| --- | --- | --- |
| D1 学生端 UI(Dev-1) | Sonnet | E.9 PreferencePage;E.13 MatchDetailPage;E.14 LearningPathPage;E.15 AiAssistantPage;E.16 HistoryPage(五页占位骨架已就位,整体替换);E.12 顶部摘要卡(完整度%/求职方向/最近生成时间)+ 页底"我的收藏与申请意向"清单表(GAP-01) |
| D2 管理端 UI(Dev-2) | Sonnet | E.17 岗位管理 JobAdminPage;E.18 字典管理 DictionaryAdminPage(技能/专业/类别 Tab);E.19 数据看板 DashboardPage;E.22 收藏与意向 InterestPage(管理员只读);用户管理 UserAdminPage |
| D3 测试开发(Dev-3) | Sonnet | 按 11.2 全部用例写测试代码:MatchEngine 8 用例、PasswordHasher 4 用例、DAO 5 用例、AccessService 权限全矩阵(@ParameterizedTest)+ 其余权限用例(1662-1675 行)、ValidationUtils、SqlScriptRunner、AiAdviceValidator、LocalFallbackLlmClient、LlmService(测试替身)、AppConfig;集成测试(Assumptions 门控 127.0.0.1 测试库);11.4 评估脚本;附录 L 计时辅助 |
| D0 基础设施(主会话) | — | ✅ 本地 MySQL 3307(独立 datadir;mysqlx 33060 同限回环);✅ Maven Wrapper / run 脚本 / .gitignore / git 基线;✅ JDK 21.0.13.1+2 → tools/jdk-21(java/javac 已验证);✅ JaCoCo 0.8.12 入 pom;✅ 基线 mvn compile 0 error(140 文件,2026-12-10 01:49);✅ PM fix batch(见 2.4);后续:G3/G4 统一构建、docs 改写、push |

### 2.3 已登记缺口(GAP)
| 编号 | 缺口 | 处置 |
| --- | --- | --- |
| GAP-01 | E.12 页底收藏/意向清单表未实现 | D1 |
| GAP-02 | 登录失败锁定是否已实现待核验 | D3 核验;未实现则登记缺陷(不夜间强补,视范围) |
| GAP-03 | MatchDetail 无每维分值字段 → 五维用 explanationJson 文字行呈现 | D1 + 文档注明 |
| GAP-04 | 表格/对话框为代码构建(非 FXML 脚手架),UI 口径需文档注明 | 文档 |
| GAP-05 | 技术设计 12.2 Docker 方案本机不可用 → 文档改写为本地独立实例(3307/独立 datadir) | D0 + 文档 |
| GAP-06 | E.18 规格"新增分类、删除"服务层未实现(无技能分类 CRUD、无删除方法);规格自身规定被引用技能只能禁用 → 降级:分类由种子提供(8 类)、删除以"停用"替代,文档注明偏差 | D2 + 文档 |
| GAP-07 | 岗位列表逐行取类别名的 N+1 查询风险(E.10/E.17) | D2 实现优先 join 预取;ST-12 实测记录,不硬卡 |
| GAP-08 | 技术设计 2.46 规则 5(审计措辞)与 E.15 3955(llm_logs 口径)冲突 → 裁决:llm_logs/audit_logs 绑定真实大模型调用,本地回退不写(实现即正确,评审异议驳回) | 文档注明 |
| GAP-09 | E.22 审计数据无 updatedAt → 显示时间用 createdAt | D2 + 文档 |
| GAP-10 | E.19 看板筛选器无服务端参数 → 看板不做筛选,只显示总榜 | D2 + 文档(descoped) |
| GAP-11 | E.20 审计标签(P27)不在用户管理页内展示 → 页面只做用户列表 / 状态切换 | D2 + 文档(显式不做) |
| GAP-12 | ST-03 边界限值以 ValidationUtils 实际常量为准,与设计文档数值有差异 | D3 出真值表 + 文档 |
| GAP-13 | 设计文档 Maven 隔离方案(项目内 .m2、不写 ~/.m2)与实际构建口径冲突:实际用 tools/maven 便携 + 用户默认 ~/.m2(aliyun 镜像预热);HANDOFF"可放宽"结论即此情形 | 交接文档改写为实际口径(P7 文档组执行中) |

### 2.4 PM fix batch 完成(2026-12-10 01:30-02:20,方案评审条件项闭环)
- StudentService 9 个画像子项写方法:管理员代维护(EDIT)+ 同事务 PROFILE_MAINTENANCE 审计;老师只读;auditIfAdmin 辅助方法。
- LearningPathService:生成 / 勾选完成 / 完结 / 归档仅学生本人(E.14 口径);老师/管理员只读。
- Skills/Projects/Experiences/Certificates 四页 editable() 与调用接线(studentId = nav.workingStudentId())。
- MainLayoutController:学生导航增加"数据看板"入口(E.19 匿名统计)。
- SkillMatchApp:初始化失败 / 数据库不可达 → 可读错误画面 + 退出按钮(ST-08 启动时口径)。
- 10 个占位页骨架(§2.2 D1/D2 范围)已建,部门整体替换内容。
- LlmService 本地回退不写 llm_logs/audit_logs = 3955 口径正确(GAP-08)。
- 验证:全仓 IDE 诊断 0 Error;基线 mvn compile 0 error;计数探针全绿(14 if / 9 处 EDIT 校验 / 9 处审计调用)。

### 2.5 冻结文件缺陷处置(D2 上报,PM 修复,2026-12-10 深夜)
- 运行时阻断缺陷:Page 构造器调用 build(),而多数页面在字段初始化器里创建控件(如 SkillsPage 的 TableView/Button)——按 JLS 12.5,超类构造器先于子类字段初始化器执行,build() 先跑、控件字段仍为 null → 每次页面导航必发 NPE(编译期不可见,D2 用独立测试类证实)。
- 修复(冻结文件,PM 动):Page 构造器移除 build();Navigator.swap() 在构造完成后、setPage 前调用 page.build()。全部页面经 swap() 单一入口,字段初始化器与 build() 开头赋值两种页面写法统一生效。验证:全仓 IDE 诊断 0 Error + 调用点计数探针(1 处);G3 clean compile 终判。
- D2 登记的冻结层限制(夜间不强补,已知限制):AdminInterestItem 无 jobId(意向记录不能跳岗位详情)、User 无 createdAt、SkillAdminRow 无 categoryId(种子 8 类内安全)、管理列表无分页(客户端过滤)。

### 2.6 P7 文档组前置交付(2026-12-10 深夜,已完成)
- 交接包文档(skillmatch-handoff-20261209)环境口径三轮改写完成并经 PM 独立抽查验收:Docker 方案清零(GAP-05)、公司字样 0、附录 A 置信度 0.944(HANDOFF #1)、学习路径统一 4-6 步(#4)、技能数统一 69(#6)、Maven/JDK 便携口径按实际改写(GAP-13)、Windows 命令等价(netstat/findstr、%TEMP%、相对路径)、版本 v1.5(附录 P 变更行 + 六处版本头)。
- 有意保留的残留:历史变更日志、HANDOFF 迁移记录行(描述"改成了什么")、种子领域数据(运维岗 Docker/Kubernetes 技能)、语言层"Java 21"表述。
- 待 P5 决定:HANDOFF #2/#3/#5/#7;13 章报告骨架与测试数字 P4 后填。

### 2.7 JaCoCo 报告根因与本机变通(2026-12-10 凌晨)
- 现象:mvn verify 全绿但报告跳过("missing execution data file");-X 取证:prepare-agent 正常设 argLine、surefire fork 命令行含 -javaagent、测试全跑——唯独 exec 文件不存在。
- 根因(双盲实验定位):JaCoCo agent 的 destfile 参数串含非 ASCII 字符(项目路径"测试")时 agent 静默写失败;destfile 为纯 ASCII 路径则正常产出 exec。Maven 自身 IO 不受影响(报告 HTML 正常生成于 target/site/jacoco)。
- 变通:mvn verify 附加 -Djacoco.destFile/-Djacoco.dataFile 指向 ASCII 路径(如 %TEMP%\skillmatch-jacoco.exec);pom 不改(纯 ASCII 路径机器默认行为正常)。
- DoD-6 口径更正:acceptance-cases 原写"总覆盖 ≥80%"系 PM 转述失真;技术设计质量属性表原文为"推荐算法覆盖 ≥80%、核心 Service ≥60%"。按原文执行:MatchEngine 实测 95.9% 行覆盖达标;service 包 53.5% 未达 → GAP-14 登记,P4 QA 补测闭合。
- 基线覆盖(182 例全绿跑出,行覆盖):总量 28.1%(ui 0% / 根包 0% 拉低)、非 UI 业务码 64.4%、service 包 53.5%(JobService 14.5% 为最大缺口)。
- commit fbd54f9:BUG-001/BUG-002/wasNull 三处主码缺陷修复(D3 报告,PM 修复,182 例复跑全绿)。

### 2.8 交付口径对齐:Maven/Docker(P7 前置,2026-12-10 凌晨)
- 发现:run.sh/run.bat 仍按已废弃口径实现(MAVEN_USER_HOME=项目内 .m2 + Wrapper 优先 + -Dmaven.repo.local),本机跑 run.sh 会往冷仓 .m2 重新全量下载依赖;README 环境表同源失真;仓库内 docker-compose.yml 与 v1.5"本机独立实例唯一口径"冲突。
- 修复:run.sh/run.bat 改为优先 tools/maven(用户默认 ~/.m2,本机已预热),无 tools 时回退 mvnw;删 MAVEN_USER_HOME 与 repo.local 参数;README 七处对齐(环境表 / 测试命令 / 目录树 / FAQ);git rm docker-compose.yml;setup-db.sh / sync-sql.sh / db/init / resources 头注释去 Docker 表述(sync 重跑后 git diff 仅头行变化,零语义漂移);skillmatch/.m2 残留删除(.gitignore 已覆盖)。
- 验证:bash -n 三脚本全过;run.bat 补回缺失检测块。

### 2.9 P4 执行与 P5 产品经理验收(2026-12-10 凌晨/清晨,已完成)
- **P4 测试部门(深夜批,Sonnet 子代理,169 次工具调用)**:新增 6 测试类 40 用例(JobServiceCrudLifecycleTest 10 / AuthServiceCoverageTest 6 / LearningPathGenerationTest 5 / ServiceFixRegressionTest 7 / BrutalInputIntegrationTest 7 / JobListVolumeTest 5),两轮夹具自修(8 处:正则与清理通配冲突、@BeforeAll BIZ-002 拦截改 raw SQL、跨学生用例走 AUTH-005/VAL 路径、ACTIVE 路径清场、绝对改相对计数、1 字公司名内联)后 mvn verify 222 全绿;报告 docs/pipeline/qa-report.md(ST 判定表 / 缺陷登记 / 夹具红线自查)。零主码改动、零 git 操作。
- **覆盖率(GAP-14 闭合)**:service 包 53.5%→74.8%(JobService / AuthService / UserService 100%、LearningPathService 79.8%;DashboardService 74 行 / DictionaryService 86 行 0%,聚合口径达标);MatchEngine 95.9% ≥80% 达标。
- **QA-DEF 判定**:001..003 撤回(javap 字节码反汇编证伪——本机显示层丢 `!`/`!=` 否定词致"条件反转"误报,与 §3.1 落盘损坏协议同族;教训入 qa-report §5);004 维持(低危:外键违规包装"系统繁忙"而非 VAL 文案)。
- **P5 PM 验收(05:22)**:①mvn verify PM 独立复跑 222 全绿(F=0/E=0/Skipped=0),jacoco.csv 亲自聚合 74.8%;git status 核实主码/既有测试/pom 零改动;②QA 报告逐项对照,发现并更正一处夸大——AC-21 字典管理服务层实际未自动化(DictionaryService 全库零测试引用),AC-21 归明早人工走查;③QA-DEF-004 裁定:维持现状登记 GAP-15 交付后改进(错误路径回滚安全/无脏数据/UI 下拉框约束下不可达/发布候选冻结纪律);④HANDOFF #2/#3/#5/#7 终判入 implementation-notes §4.1(#3 动态闭合:张三引擎 Top-1=J01 总分 91.3,设计稿 G.2"86"系估算);⑤MK 表 42 项状态更新(27 行更正、41/42 复核通过);AC 核销表入 implementation-notes §6。
- **结论**:DoD-1/2/3/6 达成;DoD-4/5(AC/ST/MK 核销)随本记录 + qa-report.md + acceptance-cases §D 完成;G5 终判留 P6 评审后。剩余人工项:11 张界面截图 / 11.3 走查 / ST-08 UI 部分(见 §6 晨间清单)。

## 3. 全员协议(P2/P4 部门必读)

### 3.1 磁盘写入损坏协议(最高优先)
本机 Write 新建 Java 文件时存在已知落盘损坏现象:文件里 `if`/`else`/`return` 关键字可能整体丢失,产生语法错误(诊断样例:"The left-hand side of an assignment must be a variable")。处理协议:
1. 每写完一个新 Java 文件,立即用 Grep(`\b(if|else|return)\b`,content 模式)核对关键语句行数是否符合预期;或看 IDE 诊断。
2. 一旦发现关键字丢失/语法错位:不要小修小补,立即整文件重写(第二次落盘正常),再验证。
3. 磁盘 Grep 结果是唯一真值;"我以为写过"不算数。
4. Edit 报"not found"时,先 Grep 目标内容当前状态,防止把已生效的修改反向套用(双重反转风险)。

### 3.2 API 真值协议
- 写任何 UI/测试代码前,必须先 Grep/Read 对应 service/model/repository 的真实签名与返回类型;禁止凭记忆或推断编写调用。
- MatchEngine 产出的 strengths/gaps/explanation JSON 键名,以 MatchEngine.java 为准。

### 3.3 共享文件冻结
D1/D2 不得修改:Navigator.java、Page.java、UI.java、Tables.java、Card.java、AppContext.java、SessionManager.java、MainLayoutController.java、app.css、SkillMatchApp.java,以及一切 service/repository/model 文件。
需要新共享能力时:在页面内做 private 实现,并在最终报告上报"建议下沉到共享层"。

### 3.4 安全红线(技术设计第 0 章)
- 密码/API Key 只进 .env/.env.example(占位);不入源码、不入 git;.env 已在 .gitignore。
- 一切监听 127.0.0.1;不启动/停止/修改 MySQL80、wampmysqld64 等系统服务;项目 MySQL 用独立 datadir 实例(3307)。
- 演示数据全虚构;LLM 输入永不包含 姓名/学号/手机号/邮箱(AiAdviceValidator 兜底);llm_logs 不记 prompt 原文。
- 报告/PPT/文档不出现"公司电脑"等公司环境字样;项目不含公司数据/账号/内网地址。

### 3.5 构建与资源禁区
- JDK 21 已就位(tools/jdk-21)且基线 mvn compile 0 error → 各部门可自行构建自测:export JAVA_HOME=…/tools/jdk-21,统一 mvn -B(或 tools/maven/bin/mvn)。
- 并行部门共用同一工作树:mvn 报错若指向他人范围的在途文件,等 2-3 分钟重跑;自己范围文件必须 0 Error。最终 G3/G4 由 D0 统一仲裁。
- 不安装系统级软件;Maven 本地仓库用默认用户目录(已预热,走 aliyun 镜像)。
- 数据库初始化走 SchemaInitializer/DataSeeder(应用内幂等),不直接跑外部 SQL。

### 3.6 部门自测定义(DoD per 批)
1. 每个新文件:Grep 关键字核验 + 签名核验通过;2. IDE 诊断(如有)0 Error;
3. 最终报告:改动文件清单、每文件验证方式、API 依赖清单、遗留疑问(不阻塞但需 PM 知晓)。

### 3.7 冻结与辅助类协议(S13)
- RadarChart、ViewLoader 加入冻结清单(与 3.3 同口径),部门不得修改。
- 需要新辅助类:在页面/测试类内做 private static 嵌套类,不新建顶层文件;确有必要新建 → 报告中列建议,D0 裁决。
- pom.xml、.gitignore、docs/pipeline/* 仅 D0 可改;发现缺陷走"上报 PM"通道,不直接修改。
- 冻结文件缺陷 → 报告列"冻结文件缺陷清单",PM 统一处置。

### 3.8 构建与测试硬条件(S14)
- G3 = mvn clean compile 0 error;JAVA_HOME 统一指向 tools/jdk-21。
- G4 = mvn test:Tests run>0、Skipped=0、Failures=0、Errors=0;禁止用 Assumption 静默跳过断言(库不可达 → 让测试失败并报告,不掩盖)。
- G4 前提:3307 实例在线;skillmatch_test 库由测试夹具自建(建库→建表→种子),不依赖人工。
- 覆盖率:mvn verify 生成 JaCoCo 报告;门限见 acceptance-cases.md DoD 6。

## 4. 门槛与时间线

| 门槛 | 判据 |
| --- | --- |
| G1 方案评审通过 | Fable 评审中标为"阻断"的项全部消化 |
| G2 开发完成 | D1/D2/D3 全部文件就位且自测报告齐 |
| G3 构建绿 | mvn clean compile 0 error(JAVA_HOME=tools/jdk-21;最终仲裁;此前一切静态核验服从它) |
| G4 测试绿 | mvn test 全绿(Tests run>0、Skipped=0、Failures=Errors=0);EV-01 出基线数字(11.4 口径);暴力测试全部执行且有结论;JaCoCo 报告生成 |
| G5 PM 验收 | acceptance-cases.md AC/ST 逐条核销或缺陷登记 |
| G6 验收评审通过 | Opus 评审:无阻断项 |
| G7 交付就绪 | 文档改写完成、截图齐(可自动部分)、git push 或本地提交齐备 |

异常处置:JDK 下载失败 → 换 Adoptium GitHub 直链重下;某部门 40 分钟无产出 → 主会话接手;阻断性缺陷 → 登记→修复→复测;验收不通过 → PM 整改→重评。

## 5. 验收用例
见 acceptance-cases.md。AC/ST/EV/MK 编号在 P4/P5/P6 阶段统一引用。

## 6. 早晨复核清单(留给用户)
- 11.3 手工清单中需人工执行的项(界面观感、演示流畅度、截图确认)
- GitHub 推送凭据:若夜间无 gh 认证,仓库已完成本地提交,早晨一条命令即可推送
- 报告/PPT 骨架是否符合预期(13 章结构)
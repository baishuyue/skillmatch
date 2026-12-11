# SkillMatch 实现说明(implementation-notes)

- 定位:课程交付的"实现与偏差说明"——修复清单、演示账号、构建/运行、与设计文档(v1.4)的偏差登记。
- 配套:README.md(快速开始)、docs/pipeline/delivery-plan.md(交付流水线记录)、docs/pipeline/acceptance-cases.md(验收用例 v1.1)。

> 2026-12-10 补充:外部代码审查见 `docs/code-review-2026-12-10.md`;算法 v2.0 安全基线见 `docs/algorithm-design.md`;v3.0 图谱特征见 `docs/algorithm-design-v3.md`;v4.0 主创新 LTR 见 `docs/algorithm-design-v4.md`;高级求职功能 Demo（免费）见 `docs/advanced-features.md`;提交优化计划见 `docs/optimization-plan.md`。当前 P0:密码空格、置信度经历完整度、GUI 截图、报告/PPT/PDF/源码包。

## 1. 环境(个人笔记本)
- JDK 21.0.13.1(Temurin,便携目录 tools/jdk-21,不依赖系统 JDK)
- Maven 3.9.9(tools/maven;Maven Wrapper 备用)
- MySQL 8.4 独立实例:127.0.0.1:3307(tcp)+ 127.0.0.1:33060(mysqlx),独立数据目录(C:\Users\30828\skillmatch-mysql-data),--no-defaults 启动;不触碰系统 MySQL80 / wamp 服务
- 依赖:JavaFX 21.0.6 / Jackson 2.18.2 / HikariCP 5.1.0 / mysql-connector-j 9.1.0 / JUnit 5.11.3 / JaCoCo 0.8.12(全部 Maven 中央仓库,固定版本)
- 一切服务只绑 127.0.0.1;数据库口令与大模型 API Key 只在 .env(不入库、不入报告/截图)

## 2. 构建 / 运行 / 测试
- 构建:JAVA_HOME 指向 tools/jdk-21;Maven 3.9.9 用 tools/maven(本地仓库 ~/.m2,aliyun 镜像已预热);mvn clean compile(0 error)/ mvn test / mvn verify(JaCoCo 报告 target/site/jacoco)
- JaCoCo 变通(本机已知问题):项目路径含非 ASCII 字符("测试")时,JaCoCo agent 对含该路径的 destfile 参数静默写失败(无报错、无 .exec、报告 goal 跳过)。本机 mvn verify 需附加 -Djacoco.destFile / -Djacoco.dataFile 指向纯 ASCII 路径(如 %TEMP%\skillmatch-jacoco.exec);报告照常生成于 target/site/jacoco。纯 ASCII 项目路径的机器无需此参数,pom 未做机器特定改动。
- 运行:run.bat / run.sh(读 .env → 设 JAVA_HOME → mvn javafx:run;脚本不检测也不启动 MySQL,需先 scripts/setup-db.sh init/start 启动实例——README 快速开始同口径)
- 运行回退链(P8-B P1-1,run.sh):JDK 依次 tools/jdk-21 → JAVA_HOME → PATH 的 java(非 21 打印警告不阻断);Maven 依次 tools/maven → sh ./mvnw(不要求执行位);`run.sh --help` 查用法,未知参数 exit 2
- 离线运行(P8-B P1-2):`mvn -B package -DskipTests` → target/skillmatch-1.0.0-shaded.jar(Main-Class=com.dgut.skillmatch.Launcher,JavaFX 21 非模块化 shade + SERVICES 合并);既有 target/skillmatch.jar(thin,无 Main-Class)保持原用途;`java -jar` 前需先加载 .env(口令仍走环境变量)
- 容器数据库(P8-B P1-3):docker-compose.yml(mysql:8.4,容器名 skillmatch-mysql,口令读 .env 的 SKILLMATCH_DB_* 变量,只绑 127.0.0.1:3307,数据卷 ./.docker/mysql 已入 .gitignore);与 setup-db.sh 本地实例二选一,不动系统 MySQL 服务;需 Docker 环境,本机未装 Docker → 此路径本机未验证
- 数据库:scripts/setup-db.sh start/status/stop/init;应用内 SchemaInitializer + DataSeeder 幂等自启(首启自建 23 表 = 22 业务表 + P8-D 新增 resume_analyses(4.7);老库按幂等补建路径自动补齐)+ 字典/演示数据
- 测试库:skillmatch_test,由测试夹具自建(断言 SELECT DATABASE();详见测试基座类)

## 3. 演示账号(种子数据全虚构;口令为交付演示内容)
见 README.md 演示账号表(admin / Advisor / student01..04;DataSeeder 源码内含演示口令字面量——S15 裁定:属交付演示内容,README 已明示;入库一律 PBKDF2 哈希)。

## 4. 修复清单
### 4.1 交接包 HANDOFF.md 七项已知设计问题的处置(1-7)+ P7 冒烟新发现(8)
1. 附录 A 置信度示例算错(应 0.944)→ 文档层面修正,不涉代码
2. D.10 TransactionManager 把业务异常包成 DataAccessException → 已修正:catch(BusinessException) 先回滚再原样上抛(含 AUTH/VAL 子类);SQLException 包装 DataAccessException(DB-001);RuntimeException 回滚后上抛;javadoc 已注明(2026-12-10 代码核验)
3. 种子数据与演示脚本不一致(附录 C 与 G)→ 已解决:种子与 C.7 逐项一致(4 名学生技能画像 / 授权开关 / 偏好映射,静态核验);演示数字以实测为准——张三 Top-1=J01 Java 后端 总分 91.3(设计稿 G.2"总分 86"系估算)、李四 J03 83.2、王五 J01 52.0、赵六 J04 81.2;报告与演示脚本用实测数字
4. 学习路径步数前后矛盾 → 设计统一 4-6 步;实现实为固定 4 步(MIN_STEPS=4:差距技能最多 3 个,不足用优势技能与已掌握技能补足,学生技能总数 <4 时 1-3 步,上界 6 不可达——2026-12-10 P6 复核更正原"按 4-6 步口径"措辞;GAP-16 登记;报告/演示按"固定 4 步"口径)
5. Precision@5 目标不可达 → EV-01 口径改"出基线数字 + 关键词基线对比,不硬卡阈值"(v1.1 已定)
6. 技能实际只有 69 个(文档按 70)→ 方向反了:库内实测 70(69 清单 + Pandas,db/seed.sql id 36);设计 v1.2 原口径即 70,v1.5 误随 HANDOFF #6 改 69 → v1.6 已统一回 70(C.4 补 Pandas 行;2026-12-10 P6 复核)
7. J04 Pandas 不在技能表 → 已解决:Pandas 在 db/seed.sql(id 36,大数据类,由 SchemaInitializer 加载;非 DataSeeder 插入),J04 必需技能可满足(演示学生赵六 Pandas 3);设计 C.4 已补 Pandas 行(v1.6)
8. P7 冒烟发现并修复三处 P0 启动缺陷(2026-12-10,PM 授权解冻发布候选):(a)app.properties 默认 db.url 用 characterEncoding=utf8mb4——Connector/J 该参数只接受 Java 编码名,连接池初始化即抛 Unsupported character encoding 'utf8mb4',应用从未能真实启动;测试侧 DbFixture 自建 URL 用的是正确 UTF-8,故 222 用例全绿未暴露 → 已改 UTF-8(设计 12.4/J.6 两处示例同步勘误,v1.7);(b)SkillMatchApp.showFatal 缺 stage.show(),致命错误窗不可见、应用无限挂死(违设计 11.4/ST-08 可读错误口径)→ 已补;(c)login/main-layout/register 三个 FXML 均缺 <?import javafx.geometry.Insets?>,FXMLLoader 默认导入不含 javafx.geometry 包,<Insets> 解析失败抛 LoadException "Insets is not a valid type"(login.fxml:10),应用卡在 splash → 三文件已补导入(设计文档无 FXML 导入块,纯实现侧问题)。复验:222 测试全绿(F=0/E=0/S=0)、开发库 22 表与 P6 基线核对一致、应用实测启动、登录页窗口可见(Win32 枚举 pid=172828)并经窗口截图 + 图像识别确认正常渲染(SkillMatch 标题/账号登录/账号密码框/登录按钮,无错误信息)

### 4.2 编码期修复(骨架落地时)
- 服务层 5 处权限条件笔误(`!=` 判定反转:AccessService / JobInterestService / JobService)
- Navigator 页面导入补齐;SkillMatchApp cssUrl;Tables MatchLevel 导入;ProgressBar css 类等装配问题

### 4.3 PM fix batch(2026-12-10 凌晨,方案评审条件项)
- StudentService 画像子项 9 个写方法:管理员代维护(EDIT)+ 同事务 PROFILE_MAINTENANCE 审计;老师只读
- LearningPathService:生成 / 勾选完成 / 完结 / 归档仅学生本人(E.14 口径)
- Skills / Projects / Experiences / Certificates 四页 editable() 与 studentId 接线(nav.workingStudentId())
- MainLayoutController:学生导航增加"数据看板"入口(E.19 匿名统计)
- SkillMatchApp:初始化失败 / 数据库不可达 → 可读错误画面 + 退出按钮(ST-08 启动时口径)

### 4.4 运行时缺陷修复(P2 期间,PM 处置冻结文件)
- D2 自测发现并独立验证:Page 构造器调用 build(),而页面控件多为字段初始化器创建——按 JLS 12.5,超类构造器先于子类字段初始化器执行,build() 读到 null → 每次页面导航必发 NPE(编译期不可见)。
- 修复:Page 构造器移除 build();Navigator.swap() 在构造完成后、setPage 前调用 page.build()。全部页面经 swap() 单一入口,两种页面写法统一生效;全仓 IDE 诊断 0 Error,G3 终判。

### 4.5 D1/D2/D3 部门产出
- D3 修复批(commit fbd54f9):BUG-001 StudentService.saveExperience 实参错位、BUG-002 LearningPathService.generateFromLatest 事务内回读未提交行、wasNull StudentDao graduation_year NULL 误读 0——三处修复的回归测试:P4 ServiceFixRegressionTest 用例 1-3/5、LearningPathGenerationTest 用例 1-3(修复前无测试覆盖,见 qa-report §3)
- D2 上报的冻结层限制已登记(§5 末段);页面装配 / 接线修复见 §4.2-4.4
- 既有 182 用例基线(11.2 全用例 + fail-not-skip 集成,库不可达即测试失败)构成回归底盘;P4 在其上新增 40 例(见 §6)

### 4.6 P8-B 可运行性与加固批(2026-12-11,方案:pipeline/p8-requirements.md §3 + optimization-plan.md §C/C2/C3、§D)
- P1-1 run.sh 回退链:JDK 依次 tools/jdk-21 → JAVA_HOME → 系统 PATH 的 java(非 21 打印警告不阻断);Maven 依次 tools/maven → sh ./mvnw(不要求执行位);`bash -n` 语法通过、`--help` 输出用法、未知参数 exit 2;快乐路径实测:tools/jdk-21 + tools/maven 命中 → mvn javafx:run 拉起 SkillMatchApp,登录窗打开,进程存活 >10s 后 Stop-Process 终止,mvn 随之正常退出(exit 0)
- P1-2 fat jar 离线运行:`mvn -B package -DskipTests` → BUILD SUCCESS;产物 target/skillmatch-1.0.0-shaded.jar(16,976,147 字节,classifier=shaded 附加,Main-Class=com.dgut.skillmatch.Launcher),既有 target/skillmatch.jar(thin,无 Main-Class)保持原用途不变;`java -jar` 实测(先 `set -a; . ./.env; set +a`):JavaFX 登录窗打开、存活 >10s 后 Stop-Process 终止;启动日志含非模块化 shade 标准告警(classes were loaded from 'unnamed module'),属预期非缺陷
- P1-3 docker-compose.yml:mysql:8.4、容器名 skillmatch-mysql、仅绑 127.0.0.1:3307、口令全读 .env 的 SKILLMATCH_DB_* 变量、数据卷 ./.docker/mysql(已入 .gitignore)、./db/init 只读挂载;本机未装 Docker(docker: command not found)→ 本机未验证,README 与 §8 按此口径登记
- P1-4 登录锁定(GAP-02 关闭)+ 密码复杂度(GAP-17 关闭):连错 5 次锁 5 分钟(AUTH-006,锁定期内正确口令也拒;成功清零、到期自动解锁),测试经可注入 Clock 确定性推进、零真实等待;复杂度在 8-64 位长度之上要求至少一个英文字母 + 一个数字(检查顺序:长度 → 首尾空格 → 复杂度,P8-A 首尾空格语义不变)
- P1-5 FK 前置校验(GAP-15 关闭):savePreference 先查 JobCategoryDao(不存在 → ValidationException「岗位类别不存在」,类别 null 仍合法)、createJob/updateJob 先查 SkillDao(不存在 → 「技能不存在」),不再落 FK 兜底 DataAccessException「系统繁忙」
- P1-6 年级 ≤20 / 个人简介 ≤1000(GAP-12 补真值):ValidationUtils 常量 GRADE_MAX_LENGTH=20 / BIO_MAX_LENGTH=1000,注册 / 本人改档 / 管理员代维护三路径全覆盖,边界 20/21、1000/1001 有用例
- 测试口径:P8-B 后全量 mvn -B test → Tests run: 268(基线 259 + 新增 9:ValidationUtilsTest +6 至 76、P8bFkAndLengthValidationTest 新增 3),Failures: 0,Errors: 0,Skipped: 0,BUILD SUCCESS;既有测试同步:StudentService/JobService 构造器新增 JobCategoryDao/SkillDao 参数 → 6 个测试文件调用点更新(JobServiceCrudLifecycleTest / ServiceFixRegressionTest / StudentServiceAdminAuditTest / JobListVolumeTest / BrutalInputIntegrationTest / AccessServiceAdditionalCasesTest),P8aBrutalPasswordTest Order(3) 纯数字/纯字母/纯中文口令按复杂度改判,AuthServiceCoverageTest ST-06 重写为锁定全流程(fiveWrongAttemptsLockThenUnlockAfterDuration)

### 4.7 P8-D 高级求职功能三件套(2026-12-11 夜,设计:docs/advanced-features.md;全为免费本地 Demo、模拟口径、全程无大模型调用)
- 总口径:推荐主算法零改动(recommendation 包与 MatchEngine 不动,黄金数字张三 91.3/李四 83.2/王五 52.0/赵六 81.2 保持);页面 19→21(新增 ResumeAnalysisPage 简历诊断、CompetitivenessPage 竞争力分析;岗位竞争度为 JobDetailPage 内嵌「竞争分析」卡片,不新增页面);表 22→23(resume_analyses,幂等补建:db/init/01-schema.sql、db/schema.sql、resources/sql/schema.sql 与 SchemaInitializer 四路同步);测试 273 基线 → 件一 314 → 件二 327 → 件三 335 全绿(QA 对抗补测 36 例后全量 371,见 §6)
- 件一 简历诊断(commit aa141c3,41 例):PiiRedactor 五类脱敏(手机/邮箱/身份证/档案姓名/学号,固定替换序、身份证先于手机号防长号段误切)+ ResumeParser 段落识别与技能抽取(词典 + 紧凑拼写变体 + 内置中文别名词典,GAP-19)+ ResumeScorer 六维(结构 20/关键词 25/证据 20/表达 15/格式 10/契合 10;关键词覆盖 0.7×必需+0.3×优先,与 MatchEngine 口径对齐)+ ResumeSuggestionBuilder 正向建议与量化改写示例;ResumeAnalysisService 落库只存 SHA-256 哈希 + 脱敏文本 + 分数 + JSON 建议(不存原文);岗位契合复用 MatchEngine.compute 纯计算、不落 match_results;老师经学生工作区(share=1)只读 + RESUME_ANALYSIS_ACCESS 审计(detail.action=LIST_HISTORY/ANALYZE/DELETE);LLM 改写设计预留、默认关闭(GAP-20);测试 PiiRedactor 5 / ResumeParser 10 / ResumeScorer 10 / ResumeSuggestionBuilder 8 / ResumeAnalysisService 8
- 件二 竞争力分析(commit 0afaaee,13 例):competition 包四个纯类——CoverageMetric(必需技能加权覆盖与 MatchEngine.weightedCoverage 同口径:等级≤0 记 0、min(等级/要求等级,1) 按权重加权;独立成类因推荐包私有实现不可跨包引用,张三对 J01 = 8/8.5 黄金口径锁定)/ PeerPool(固定种子 20261211 生成 120 名合成同伴,设计区间 100-200)/ CompetitivenessCalculator(六维 0.35 目标岗位覆盖 + 0.20 技能等级 + 0.15 项目质量 + 0.15 实习 + 0.10 证书 + 0.05 偏好匹配,真实学生与合成同伴同一 normalize 归一路径)/ PercentileCalculator(count(peer<me)/(N-1)×100,N<10 样本不足,同分不算「超过」);CompetitivenessService 池 = 4 名演示学生(除本人)+ 120 合成同伴,本人六维取真实画像(偏好 MatchEngine.compute 纯计算 preferenceScore/20,不落库);老师/管理员经学生工作区分析写 COMPETITIVENESS_ACCESS 审计(detail.action=ANALYZE);建议「提升空间」式正向措辞并联动目标岗位差距;CompetitivenessPage 专业/方向/年级三级筛选(含「不限」)+ 综合分 + 「超过 X% 的模拟同伴」+ 六维雷达 + 样本量标注;导航学生/工作区双分支「竞争力分析」
- 件三 岗位竞争度(同批提交,8 例):JobCompetitionCalculator(§4.3:指数 = 100×0.30 匹配率 + 0.25 平均覆盖 + 0.20 最高覆盖 + 0.15 技能稀缺度 + 0.10 薪资吸引力;匹配候选人 = 加权覆盖 ≥ 0.6;等级 <40 低 / 40-70 中 / >70 高,边界归「中」;薪资吸引力 = 岗位中位数/同类(同类别 PUBLISHED)岗位中位数,截断 [0,1.5] 后 ÷1.5 归一,样本缺失取中性值 1/1.5)+ JobCompetitionService(§8.4 requireLogin:所有登录用户可看聚合、无审计;「你的覆盖率/排名」仅登录学生本人,rank = 1 + 覆盖率高于你的候选人数、同分不晋级;池 = 4 演示学生真实口径(CoverageMetric,张三 8/8.5)+ 120 合成同伴 PeerPool 原始覆盖;热门技能 = 权重降序前 4 必需技能;合成同伴逐技能掌握按「权重降序前缀」确定性近似,GAP-22)+ JobDetailPage 内嵌「竞争分析(模拟)」卡片(majorCard 后、refresh 内 UI.db 加载、不动既有内容;所有数字标「模拟」;非学生不显示「你的排名」;样本不足标注「样本不足」);测试:指数公式与等级边界 / 薪资截断归一 / 空池聚合(无候选人)/ 张三 J01 真实口径与同种子池复算(8/8.5、池 123、匹配/平均/最高/排名复算)/ 同类薪资中位数复算 / 非学生与无档案账号只看聚合且零审计 / requireLogin AUTH-003 与岗位不存在 / 措辞无负向人身比较且不出现候选人姓名
- 免费口径(设计 §9/§10):三件套不宣称真实竞争人数/真实薪资/真实用户对比;模拟同伴与竞争数据全部标注「模拟」;无新增外部依赖、无大模型调用,全部本地计算
- 实测数字(演示数据全虚构,固定种子确定性可复现):简历诊断演示简历总分 70.4(良好匹配,截图 13/14);竞争力分析张三对 J01 样本量 124(件二口径);岗位竞争度 J01 竞争指数 61.6/100(中竞争,等级区间 40-70)、张三覆盖率 0.94(=8/8.5)、「你的排名」4/124(候选人池 123 + 本人),J09 竞争指数 61.0(中竞争,截图 17/18)

## 5. 偏差登记(与设计 v1.4)
完整登记见 delivery-plan.md §2.3(GAP-01..13)与本表(GAP-01..18,实现侧终表);实现侧汇总:
| 编号 | 偏差 |
| --- | --- |
| GAP-01 | E.12 页底收藏/意向清单 → D1 页内实现 |
| GAP-02 | 【2026-12-11 已关闭,P8-B P1-4】登录失败锁定:AuthService 内存 LoginLockout(ConcurrentHashMap,按用户名计数),连错 5 次锁定 5 分钟,锁定期内正确口令也拒(AUTH-006「临时锁定」文案),成功登录清零、到期自动解锁;内存实现重启失效(计数不落库,重启即清零,属演示口径可接受,§8 已知限制保留该句);测试经可注入 Clock 确定性推进零真实等待(AuthServiceCoverageTest ST-06 重写) |
| GAP-03 | 匹配详情每维分值无字段 → explanation 文字行呈现 |
| GAP-04 | 表格/对话框为代码构建(非 FXML 脚手架) |
| GAP-05 | 技术设计 12.2 Docker 方案本机不可用 → 本机独立实例 3307(独立 datadir) |
| GAP-06 | 字典删除不在实现范围 → 停用替代(种子提供 11 个技能分类 / 10 个岗位类别) |
| GAP-07 | 岗位列表类别名逐行查询风险 → join 预取,ST-12 实测记录 |
| GAP-08 | llm_logs/审计绑定真实大模型调用(设计 2.46 vs 3955 冲突的裁决不变);三态实况(2026-12-10 P6 复核按 LlmService 与 LlmServiceIntegrationTest 实况更正原"本地回退不写"概括):未配置/关闭 → 不写(设计 6.7.8/L3992);远程失败 → 写 FAILED/FALLBACK llm_logs + 老师/管理员代生成时 AI_ASSIST 审计(设计 2.46/L3652);当日超限 → ValidationException 明确报错 |
| GAP-09 | E.22 显示时间用 createdAt(无 updatedAt) |
| GAP-10 | E.19 看板筛选器 descoped(只显总榜) |
| GAP-11 | 【2026-12-11 已关闭,P9 F-01】E.20 审计标签不在用户管理页内展示(原显式不做)→ 改为独立管理员「审计与 AI 用量」页(audit-usage):审计日志与 AI 用量按动作/用户/时间筛选、分页、导出 CSV,查看与导出本身也写审计;用户管理页仍不嵌审计标签(原「显式不做」的页面位置口径改为独立页) |
| GAP-12 | 边界限值以实现为准,与设计 10.4(L1559-1570/L3858/L3930)差异对照——用户名 3-50 位(设计 4-20)、学号 6-30 位纯数字(设计 10-20 位数字/字母)、岗位名称 2-50(设计 2-100)、岗位描述 ≤2000(设计 ≤5000)、项目描述 ≤500(设计 ≤2000)、城市 ≤20(设计 ≤50);实现真值 = ValidationUtils 常量(用户名/密码/学号)+ 服务调用点字面量(其余字段),运行时断言见 ValidationUtilsTest 66 例 + BrutalInputIntegrationTest 用例 2(14 字段);岗位侧字段不在运行时真值表内(2026-12-10 P6 复核补齐本对照表);P8-B(P1-6,2026-12-11)新增并已入运行时真值表:年级 ≤20(students.grade VARCHAR(20);注册/本人改档/管理员代维护三路径)、个人简介 ≤1000(bio 为 TEXT,应用层限 1000;ValidationUtilsTest 边界用例) |
| GAP-13 | 设计文档 Maven 隔离方案(项目内 .m2)→ 实际用 tools/maven + 用户默认 ~/.m2(aliyun 镜像),文档已按实际口径改写 |
| GAP-14 | 核心 Service(service 包)行覆盖门限 ≥60% → P4 补测闭合:53.5%→74.8%(938 行);JobService / AuthService / UserService 100%、LearningPathService 79.8%;DashboardService / DictionaryService 0%(聚合口径达标,看板/字典 UI 走明早人工);推荐算法 MatchEngine 95.9% ≥80% 达标 |
| GAP-15 | 【2026-12-11 已关闭,P8-B P1-5】原 QA-DEF-004(低危):savePreference 传不存在的岗位类别、createJob 传不存在的技能 id → 外键违规包装 DataAccessException("系统繁忙")而非 VAL 友好文案。现已补服务层前置存在性校验:savePreference 先查 JobCategoryDao(不存在 → ValidationException「岗位类别不存在」,类别 null 仍合法)、createJob/updateJob 的 validateJob 先查 SkillDao(不存在 → 「技能不存在」),不再落 FK 兜底;正负路径见 P8bFkAndLengthValidationTest(2026-12-10 P6 登记原文见 qa-report/delivery-plan,处置已落地) |
| GAP-16 | 学习路径步数:设计口径 4-6 步,实现为固定 4 步(MIN_STEPS=4:差距技能最多 3 个,不足用优势技能与已掌握技能补足;学生技能总数 <4 时 1-3 步;上界 6 不可达);报告/演示按"固定 4 步"表述(2026-12-10 P6 复核更正 §4.1-#4 措辞) |
| GAP-17 | 【2026-12-11 已关闭,P8-B P1-4】密码复杂度:设计 10.4(L1562/L3858)"至少 8 位,包含字母和数字"。requirePassword 现在在 8-64 位长度之上补「至少一个英文字母(A-Za-z)+ 至少一个数字(0-9)」(检查顺序:长度 → 首尾空格 → 复杂度,P8-A 首尾空格语义不变);注册路径全覆盖,纯数字/纯字母/纯中文密码按复杂度拒绝(P8aBrutalPasswordTest Order(3) 同步翻转);种子口令 Admin@123 / Advisor@123 / Student@123 天然合规;登录侧无格式校验不变(口径不动) |
| GAP-18 | 注册专业:设计 10.4(L3858)"专业必选",实现专业可空(AuthService 注册允许 null,画像显示"未选择",AC-02 v1.1 增补口径);报告按实现口径表述 |
| GAP-19 | 【P8-D 件一】技能抽取口径:设计(L139-140)"使用 skills + skill_aliases 表,支持中文别名(如「消息队列」→RabbitMQ)" → 实现库无 skill_aliases 表 → 内置中文别名词典(代码内常量映射,与技能词典、紧凑拼写变体配合);无 DB 依赖、本地确定性;后续扩充改词典常量并重跑 ResumeParserTest 即可 |
| GAP-20 | 【P8-D 件一】改写示例口径:设计 §2.10(L188-194)"可选 LLM 改写,LLM 只做改写不做打分" → 实现全程本地模板改写(含量化指标示例),LLM 路径设计预留、默认关闭(与 §8 已知限制「大模型默认关闭」同口径);简历原文不进日志、不进 LLM、不进报告(设计 L498 隐私原则兑现) |
| GAP-21 | 【P8-D 三件套】老师/管理员只读视图与审计的落地方式:设计 L230/L233/L490-491「老师查看已授权学生的诊断/竞争力(只读)、访问写审计」→ 件一/件二经学生工作区(share=1 授权数据看板入口)只读 + RESUME_ANALYSIS_ACCESS(detail.action=LIST_HISTORY/ANALYZE/DELETE)/ COMPETITIVENESS_ACCESS(detail.action=ANALYZE)审计;件三岗位竞争度按设计 §8.4 为所有登录用户只读聚合,设计未要求审计、实现未写审计(测试断言无审计增量);「你的覆盖率/排名」仅学生本人可见,非学生仅聚合 |
| GAP-22 | 【P8-D 件三】合成同伴逐技能口径:设计 §4.3 技能稀缺度按「掌握该技能的候选人比例」统计,但合成同伴(PeerPool)无逐技能等级、设计未定义其数据来源 → 「权重降序前缀掌握」确定性近似:总覆盖 c 的同伴掌握累计权重占比 ≤ c 的前缀技能(从最高权重技能向下掌握,掌握量与其总覆盖自洽);演示学生按真实等级(level>0 即掌握);岗位无必需技能时合成同伴覆盖记 0;高权重技能相对普及、低权重技能相对稀缺,与稀缺度语义方向一致 |
| GAP-23 | 【2026-12-11 已关闭,P9 D-07】终验收评审 C-1:登录失败锁定的计数键原为登录输入的原样用户名,而 MySQL utf8mb4_0900_ai_ci 下用户名比较不区分大小写,student01/Student01/STUDENT01 各计各的 5 次失败即可绕过锁定。已修复:AuthService.login 先 `findAuthByUsername` 取库内规范用户名作锁定键(查不到才回退输入值),失败计数/锁定查询/成功清除三处共用同一键;回归用例 `AuthServiceCoverageTest`「D-07 回归:大小写变体共享失败计数(5 次即锁定,变体不解锁,会话取规范用户名)」覆盖混合变体 5 次失败→三种写法均 AUTH-006→注入 Clock 推进 5 分钟后任意变体可正常登录。已知边界:锁定计数仍为进程内内存口径(跨进程/重启不共享),属课程范围既有设计 |

另有 D2 上报的冻结层限制(已知限制,夜间不强补):AdminInterestItem 无 jobId(意向记录不能跳岗位详情)、User 无 createdAt、SkillAdminRow 无 categoryId(种子 11 类内安全)、管理列表无分页(客户端过滤)。

## 6. 测试与验收结果(P4 终判 + P5 核销,2026-12-10)
- mvn -B verify:Tests run: 222(基线 182 + P4 新增 40),Failures: 0,Errors: 0,Skipped: 0,BUILD SUCCESS(约 7.4s);PM 独立复核同口径全绿(主码 / 既有测试 / pom 零改动,经 git status 核实)→ G3 / G4 通过,DoD-1 / 2 / 6 达成
- P4 新增 40 用例:JobServiceCrudLifecycleTest(10)/ AuthServiceCoverageTest(6)/ LearningPathGenerationTest(5)/ ServiceFixRegressionTest(7)/ BrutalInputIntegrationTest(7)/ JobListVolumeTest(5);判定与证据:docs/pipeline/qa-report.md
- ST-01..12:11 项 PASS(ST-06 按 GAP-02 已知限制口径:连错 5 次后正确口令仍可登);ST-08 服务层自动化,启动错误画面 / 断连回调 UI 部分明早人工(逐项判定表 qa-report §2)
- AC 核销(P5):服务层自动化 = AC-01..AC-16、AC-18..AC-20、AC-23..AC-25(P4 全绿佐证);AC-21 字典管理服务层未自动化(DictionaryService 0%,PM 核销时更正 QA §7 表述)→ 明早人工走查;AC-22 看板 UI 明早人工;AC-17 页底清单 UI(GAP-01 页内实现)明早人工;各 AC 的界面表现随 MK 截图项明早人工
- BUG-001 / BUG-002 / wasNull 回归:qa-report §3(修复前无测试覆盖,现已补)
- JaCoCo(行覆盖):MatchEngine 95.9%(≥80% 达标);service 包 74.8%(938 行,≥60% 达标,GAP-14 闭合);非 UI 业务码(剔除 ui 包与根包)75.6%(2678/3540),全量 33.1%
- EV-01 稳定性:复跑持平 P@3=0.333 / P@5=0.200 / MRR=1.000,Top-3 明细无漂移(确定性可复现);演示实测数字:张三 Top-1=J01 总分 91.3、李四 J03 83.2、王五 J01 52.0、赵六 J04 81.2(设计稿 G.2"总分 86"系估算,以实测为准)
- ValidationUtils 真值表:ValidationUtilsTest 66 例 + BrutalInputIntegrationTest 1-2(14 字段 maxLength 逐项)
- P8-D 三件套(2026-12-11 夜):全量 mvn -B test → Tests run: 335(273 基线 + 件一 41 + 件二 13 + 件三 8),Failures: 0,Errors: 0,Skipped: 0,BUILD SUCCESS;七个新测试类 62 例 = PiiRedactorTest 5 / ResumeParserTest 10 / ResumeScorerTest 10 / ResumeSuggestionBuilderTest 8 / ResumeAnalysisServiceTest 8(件一)/ CompetitivenessServiceTest 13(件二)/ JobCompetitionServiceTest 8(件三);实现口径与偏差见 §4.7 / GAP-19..22;推荐黄金数字无漂移(eval-report 两文件跑后还原)
- P8-D QA 对抗验收(同批 0f68e09):新增三件套对抗测试 36 例 = PiiRedactorQaAdversarialTest 7 / ResumeScorerQaIndependentTest 5 / CompetitionQaIndependentTest 14 / P8dQaAdversarialServiceTest 10,全量 mvn -B test → Tests run: 371(335 + QA 36),Failures: 0,Errors: 0,Skipped: 0,BUILD SUCCESS;三件套测试合计 98 例(开发 62 + QA 36);QA 测试数据残留 0、eval 黄金数字无漂移
- P9 收尾(2026-12-11):alg/app/ui 三工作树合并后全量 `mvn -B test` → **Tests run: 484, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS**(371 基线 + P9 新增 113:版本体系/缺陷修复/降级链/V4GateEvaluationTest/LtrCoreTest 等);四版本 2.0/2.1/3.0/4.0 并存,默认版本按预注册闸门取 **3.0**(v4 G1 FAIL、G2/G3 PASS,v3 自身验收 PASS,见 `docs/pipeline/eval-report-v4.md`,阈值未改);v4 训练与评估数据为合成数据(课程级模拟),非真实招聘数据;推荐页提供版本切换与 v4 校准/归因/图谱路径/反事实展示;UI 可见文案「公司」→「用人单位」;表 24→26(v3 图谱 skill_aliases/skill_relations)、主功能页面 21→24(审计与 AI 用量/我的订阅/简历导出);D-01/02/03/07/08 缺陷全部关闭(GAP-23 已修)

## 7. 截图清单(11.3 手工验收项)
✅(2026-12-11 夜 P8-C 完成):`src/test/java/com/dgut/skillmatch/ui/ScreenshotHarness.java` 程序化驱动真实 UI(Platform.startup 起 JavaFX、ViewLoader controllerFactory 注入真实控制器、页面切换全走真实导航方法,无鼠标机器人)生成 18 张 PNG,统一 1280×780,输出至 `docs/screenshots/`:

| # | 文件 | 身份/状态 | 内容要点 |
|---|------|-----------|----------|
| 01 | 01-login.png | 登录态 | 账号/密码框空态(无明文口令)、SkillMatch 蓝标、演示账号提示行 |
| 02 | 02-home.png | 学生01 张三 | 首页:KPI 行 + 最新推荐运行表(匹配徽标) |
| 03 | 03-skills.png | 学生01 | 技能画像:七维雷达(Git/Java/Linux/MySQL/RabbitMQ/Redis/Spring Boot)+ 技能表斑马纹 |
| 04 | 04-jobs.png | 学生01 | 岗位库:搜索栏 + 7 列表格 + 分页 |
| 05 | 05-job-detail.png | 学生01 | 岗位详情 J01:分类标签 + 必需技能/适配专业表 |
| 06 | 06-recommendation.png | 学生01 | 智能推荐:KPI(完整度/方向/最近日期)+ 算法版本下拉 + 推荐运行表 + 生成按钮 |
| 07 | 07-match-detail.png | 学生01 | 最新运行 J01 匹配详情:KPI + 五维拆解 + 算法洞察卡(图谱路径/反事实/v4 归因,页面滚动可达) |
| 08 | 08-learning-path.png | 学生01 | 学习路径:生成按钮 + 历史表 |
| 09 | 09-ai-assistant.png | 学生01 | AI 助手:LLM 默认关闭 → 本地降级内容(fallback 徽标 + 免责说明) |
| 10 | 10-dashboard.png | 学生01 | 数据看板:全站汇总 KPI×5 + 技能采纳榜/岗位需求榜 + 匿名统计说明 |
| 11 | 11-job-admin.png | admin | 岗位管理表格 + 操作按钮 |
| 12 | 12-user-admin.png | admin | 用户管理表格 |
| 13 | 13-resume-analysis-input.png | 学生01 | 简历诊断输入:隐私提示 banner + 全虚构演示简历文本 + 目标岗位 J01 |
| 14 | 14-resume-analysis-result.png | 学生01 | 诊断结果:总分 + 六维雷达 + 缺失关键词标签 + 建议 |
| 15 | 15-competitiveness.png | 学生01 | 竞争力分析(目标 J01):综合竞争力分 + 六维雷达 |
| 16 | 16-competitiveness-detail.png | 学生01 | 竞争力下滚视图:优势维度/差距/建议 |
| 17 | 17-job-competition.png | 学生01 | J01 详情页内嵌竞争分析卡片上半(竞争指数/匹配候选人/覆盖率/你的覆盖率与排名) |
| 18 | 18-job-competition-2.png | 学生01 | J09 全栈岗卡片下半(热门技能/薪资对比/指数构成/建议) |

- 运行口径:`../tools/maven/bin/mvn -B test -Dtest=ScreenshotHarness -Dui.screenshots=true`(约 30s);类名无 Test 后缀 → 常规 `mvn -B test` 不扫描该类(Skipped 保持 0);类内再以 Assumptions.assumeTrue 双保险(不传 ui.screenshots=true 即整体跳过不产图)
- 自查口径:每张像素级校验(尺寸 1280×780、导航高亮 rank 与身份菜单数 16/16 或 6/6、选中块 #1F4E79 平涂 + 白字、核心内容色块计数——雷达填充/列头带/匹配徽标四色/主按钮/斑马纹/KPI 蓝等)+ 视觉模型看图抽查(01 空口令无明文、03 七维雷达网格环轴线标签清晰、10 红色近邻像素为图表橙柱而非报错):18/18 通过;文本颜色因 LCD 亚像素抗锯齿无精确色点,统一容差计数;禁用按钮经 Modena 半透明混色只登记不判定
- 过程实证修复一处真缺陷:app.css `.table .column-header-background{#EEF2F8}` 单独不生效——Modena 对每个 `.column-header` 格子按三层背景(-fx-box-border/-fx-inner-border/-fx-body-color)逐格绘制、整条盖住背景面板;已补 `.table .column-header,.table .filler` 同底色(隔离探针 A/B 复现:修复前整带 #EEF2F8 475px+灰梯 7996px,修复后 13333px 平涂零残留),含表页重截后列头带实测平涂 #EEF2F8(23946-50424px)
- 非缺陷口径登记:1)登录/注册表单为「整场景卡片」布局(login.fxml 注释明示;StackPane 将卡片拉伸满窗而非居中 380px 卡,register.fxml 同款);2)雷达网格环/轴线为 1px AA 线(像素级无精确色点,容差计数仍数万)但视觉清晰;3)页面 ERROR_RED 近邻像素(实测 16-6466px)为匹配徽标红字/图表橙柱/LCD-AA 文字边缘,散点图证实非报错元素,不作报错判定
- 复验:常规 `mvn -B test` → Tests run: 484(P9 合并后基线),Failures: 0,Errors: 0,Skipped: 0(截图类无 Test 后缀不进常规扫描),BUILD SUCCESS;P9 合并后已用同一 harness 重拍 18 张(含版本下拉/算法洞察卡布局),eval 黄金数字无漂移

## 8. 已知限制
- 登录失败锁定为进程内内存实现(GAP-02 已于 2026-12-11 关闭):连错 5 次锁 5 分钟(AUTH-006,锁定期内正确口令也拒),计数不落库 → 应用重启即清零(演示口径可接受)。锁定按用户名隔离且不校验来源:陌生人连错 5 次可把任意账号(含 admin)锁 5 分钟——课程单机演示口径的已知取舍
- 数据看板筛选器未实现(GAP-10):只显示总榜
- 管理列表(用户/意向)无分页:客户端过滤,种子量级无压力(ST-09 留记录)
- 大模型默认关闭;失败自动降级本地建议(结果标注 fallback)
- Docker Compose 数据库(P8-B P1-3)需 Docker 环境:本机未装,该路径本机未验证,不影响其余启动方式
- 本地独立 MySQL 实例(GAP-05):交付说明按"本机安装的 MySQL 8.4 独立实例"口径;docker-compose.yml 仅为可选替代路径(需 Docker,本机未验证,不改变交付口径)
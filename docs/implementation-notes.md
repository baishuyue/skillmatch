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
- 数据库:scripts/setup-db.sh start/status/stop/init;应用内 SchemaInitializer + DataSeeder 幂等自启(首启自建 22 表 + 字典/演示数据)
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

## 5. 偏差登记(与设计 v1.4)
完整登记见 delivery-plan.md §2.3(GAP-01..13)与本表(GAP-01..18,实现侧终表);实现侧汇总:
| 编号 | 偏差 |
| --- | --- |
| GAP-01 | E.12 页底收藏/意向清单 → D1 页内实现 |
| GAP-02 | 登录失败锁定未实现 → 已知限制(正确口令随时可登) |
| GAP-03 | 匹配详情每维分值无字段 → explanation 文字行呈现 |
| GAP-04 | 表格/对话框为代码构建(非 FXML 脚手架) |
| GAP-05 | 技术设计 12.2 Docker 方案本机不可用 → 本机独立实例 3307(独立 datadir) |
| GAP-06 | 字典删除不在实现范围 → 停用替代(种子提供 11 个技能分类 / 10 个岗位类别) |
| GAP-07 | 岗位列表类别名逐行查询风险 → join 预取,ST-12 实测记录 |
| GAP-08 | llm_logs/审计绑定真实大模型调用(设计 2.46 vs 3955 冲突的裁决不变);三态实况(2026-12-10 P6 复核按 LlmService 与 LlmServiceIntegrationTest 实况更正原"本地回退不写"概括):未配置/关闭 → 不写(设计 6.7.8/L3992);远程失败 → 写 FAILED/FALLBACK llm_logs + 老师/管理员代生成时 AI_ASSIST 审计(设计 2.46/L3652);当日超限 → ValidationException 明确报错 |
| GAP-09 | E.22 显示时间用 createdAt(无 updatedAt) |
| GAP-10 | E.19 看板筛选器 descoped(只显总榜) |
| GAP-11 | E.20 审计标签不在用户管理页内展示(显式不做) |
| GAP-12 | 边界限值以实现为准,与设计 10.4(L1559-1570/L3858/L3930)差异对照——用户名 3-50 位(设计 4-20)、学号 6-30 位纯数字(设计 10-20 位数字/字母)、岗位名称 2-50(设计 2-100)、岗位描述 ≤2000(设计 ≤5000)、项目描述 ≤500(设计 ≤2000)、城市 ≤20(设计 ≤50);实现真值 = ValidationUtils 常量(用户名/密码/学号)+ 服务调用点字面量(其余字段),运行时断言见 ValidationUtilsTest 66 例 + BrutalInputIntegrationTest 用例 2(14 字段);岗位侧字段不在运行时真值表内(2026-12-10 P6 复核补齐本对照表) |
| GAP-13 | 设计文档 Maven 隔离方案(项目内 .m2)→ 实际用 tools/maven + 用户默认 ~/.m2(aliyun 镜像),文档已按实际口径改写 |
| GAP-14 | 核心 Service(service 包)行覆盖门限 ≥60% → P4 补测闭合:53.5%→74.8%(938 行);JobService / AuthService / UserService 100%、LearningPathService 79.8%;DashboardService / DictionaryService 0%(聚合口径达标,看板/字典 UI 走明早人工);推荐算法 MatchEngine 95.9% ≥80% 达标 |
| GAP-15 | QA-DEF-004(低危,交付后改进):savePreference 传不存在的岗位类别、createJob 传不存在的技能 id → 外键违规包装 DataAccessException("系统繁忙")而非 VAL 友好文案(createJob 的岗位类别经 validateJob 有前置校验 JobService:225,upsertSkill 有前置校验——缺前置校验的仅此两处,2026-12-10 P6 复核收紧原措辞);无脏数据、事务回滚安全、UI 下拉框约束下不可达(静态判断);维持现状不改主码(发布候选冻结),交付后补前置存在性校验 |
| GAP-16 | 学习路径步数:设计口径 4-6 步,实现为固定 4 步(MIN_STEPS=4:差距技能最多 3 个,不足用优势技能与已掌握技能补足;学生技能总数 <4 时 1-3 步;上界 6 不可达);报告/演示按"固定 4 步"表述(2026-12-10 P6 复核更正 §4.1-#4 措辞) |
| GAP-17 | 密码复杂度:设计 10.4(L1562/L3858)"至少 8 位,包含字母和数字",实现 PASSWORD 仅限 8-64 位长度(复杂度未实现;AC-02 弱密码用例只测 7 位长度);不改主码(发布候选冻结),交付后可补字符类别校验 |
| GAP-18 | 注册专业:设计 10.4(L3858)"专业必选",实现专业可空(AuthService 注册允许 null,画像显示"未选择",AC-02 v1.1 增补口径);报告按实现口径表述 |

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

## 7. 截图清单(11.3 手工验收项)
⏳(P7 后填)

## 8. 已知限制
- 登录失败锁定未实现(GAP-02):连续错误无锁定,正确口令随时可登(无隐性锁死)
- 数据看板筛选器未实现(GAP-10):只显示总榜
- 管理列表(用户/意向)无分页:客户端过滤,种子量级无压力(ST-09 留记录)
- 大模型默认关闭;失败自动降级本地建议(结果标注 fallback)
- 本地独立 MySQL 实例(GAP-05):交付说明按"本机安装的 MySQL 8.4 独立实例"口径,不涉及 Docker
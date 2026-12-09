# SkillMatch 交付就绪评审(P6 验收评审意见)

| 项 | 内容 |
| --- | --- |
| 评审阶段 | P6 交付就绪评审(流水线 P0 至 P7 的 G6 门槛) |
| 评审对象 | 仓库快照 `fc68be6`(分支 main,17 个提交;复跑前后工作树干净,本文件是评审期间唯一新增的文件,尚未提交) |
| 评审日期 | 2026-12-10 |
| 仓库根(下文记 R) | `C:/Users/30828/Desktop/测试/java-final-handoff/skillmatch` |
| 交接包根(下文记 H) | `C:/Users/30828/Desktop/测试/java-final-handoff/skillmatch-handoff-20261209` |
| 文件性质 | 给 PM 的评审意见,不是命令;PM 复核后裁决 |

评审边界(自证):仓库内除本文件外零写入;零 git 写操作(只用了 rev-parse、status、ls-files、log、grep、show、branch、stash list 等只读命令);未重启或停止 3307 实例;只读 SQL 仅 SELECT;测试只经 `mvn verify` 写 skillmatch_test;本文件不含 `.env` 的任何值,也不含任何口令。

证据口径(显示层噪声协议):凡静态读码得出的结论,都先经字节级或运行时实证才写入——`javap -c -p` 反汇编、`grep -n` 直读磁盘、测试运行时断言(222 例全绿)、只读 SQL 计数。未能实证的单独标注为“未实证疑问”,不计为缺陷。

## 1. 结论速览

**结论:有保留通过。无阻塞项;保留项 9 条(见 §4)。保留项全部是文档口径、登记文字和尚未执行的人工项,不需要改主码(除非 §2.6 R1 的界面走查发现缺陷)。**

| 任务 | 结果 | 摘要 |
| --- | --- | --- |
| T1 构建门独立复跑 | 通过 | BUILD SUCCESS;Tests run 222 / Failures 0 / Errors 0 / Skipped 0(21 个测试类);service 74.8%(702/938);recommendation 包 95.9%(372/388)。与预期零偏差 |
| T2 合规红线扫描 | 5 项通过,1 项发现 | (a)(c)(d)(e)(f) 通过;(b)“公司电脑”字面量命中 2 处,均为红线规则原文的引用而非违规内容,但须在进入任何提交物之前改写 |
| T3 数字口径交叉核对 | 核心数字全部一致;文档缺陷 12 条 | 222、95.9%、74.8%、EV-01、22 表、13 岗位、4 学生、Top-1、42 项均一致且属实。不实或过时:技能数 69(实际 70)、“8 类”(实际技能分类 11、岗位类别 10)、非 UI 64.4%(现 75.6%)、GAP-01..14(实际 ..15)、README 与 pom 的“Assumption 自动跳过”表述等 |
| T4 GAP 登记诚实性 | 2 项属实,2 项部分不符 | GAP-02 属实;GAP-15 基本属实(一处措辞不符);GAP-08 登记属实但 AC-19b 用例文字与代码、测试相反;GAP-12 登记与实际不符 |
| T5 HANDOFF 处置核实 | 4 项处置属实 | #2 属实(javap);#3 属实(实测复现);#4 属实(措辞需微调);#7 实质属实(归属表述不准)。另 #6 的文字与实际相反 |
| T6 交付风险 | 9 条 | 首位风险:JavaFX 应用从未启动过(开发库 0 表,ui 包行覆盖 0%) |
| T7 结论 | 有保留通过 | 见 §4 |

## 2. 七项任务逐项结果

### 2.1 T1 构建门独立复跑 —— 通过

命令(与任务给定门等价;两个 `-Djacoco.*` 是本机非 ASCII 项目路径下 JaCoCo agent 的已知变通,不是缺陷):

```bash
export JAVA_HOME=/c/Users/30828/Desktop/测试/java-final-handoff/tools/jdk-21
cd /c/Users/30828/Desktop/测试/java-final-handoff/skillmatch
../tools/maven/bin/mvn -B verify \
  -Djacoco.destFile=C:/Users/30828/AppData/Local/Temp/skillmatch-jacoco-review.exec \
  -Djacoco.dataFile=C:/Users/30828/AppData/Local/Temp/skillmatch-jacoco-review.exec
```

输出摘要(后台任务回执,起 05:31:06,止 05:31:14):

```
[INFO] Analyzed bundle 'SkillMatch' with 203 classes
[INFO] BUILD SUCCESS
[INFO] Total time:  7.249 s
[INFO] Finished at: 2026-12-10T05:31:14+08:00
```

- surefire 汇总(由 `target/surefire-reports/*.txt` 聚合):classes=21 run=222 failures=0 errors=0 skipped=0;构建日志无 [WARNING]、[ERROR] 行。
- 各类用例数:AppConfigTest 11、Ev01EvaluationTest 1、AiAdviceValidatorTest 12、LlmServiceIntegrationTest 12、LocalFallbackLlmClientTest 6、MatchEngineTest 8、DaoIntegrationTest 5、AccessServiceAdditionalCasesTest 12、AccessServiceMatrixTest 21、AuthServiceCoverageTest 6、JobServiceCrudLifecycleTest 10、LearningPathGenerationTest 5、LearningPathSelfOnlyTest 6、ServiceFixRegressionTest 7、StudentServiceAdminAuditTest 4、BrutalInputIntegrationTest 7、JobListVolumeTest 5、StressAndBoundaryTest 5、PasswordHasherTest 4、SqlScriptRunnerTest 9、ValidationUtilsTest 66。
- JaCoCo 行覆盖(`target/site/jacoco/jacoco.csv`,2026-12-10 05:31 生成):

| 包 | 覆盖 / 总行数 | 行覆盖 |
| --- | --- | --- |
| service | 702 / 938 | 74.8% |
| recommendation | 372 / 388 | 95.9%(MatchEngine 类 306 / 319,95.9%) |
| util | 168 / 182 | 92.3% |
| config | 56 / 62 | 90.3% |
| model | 129 / 151 | 85.4% |
| repository | 864 / 1143 | 75.6% |
| llm | 307 / 456 | 67.3% |
| database | 63 / 203 | 31.0% |
| exception | 17 / 17 | 100% |
| ui | 0 / 4496 | 0% |
| 根包(SkillMatchApp) | 0 / 64 | 0% |

- 派生口径:全量行覆盖 33.1%(2678/8100);非 UI 业务码(排除 ui 包与根包)75.6%(2678/3540)。qa-report §4 的逐类数字(AuthService、JobService、UserService 100%,LearningPathService 79.8%,StudentService 85.5%,RecommendationService 89.3%,JobInterestService 98.2%,AccessService 97.1%,DashboardService 0% 74 行,DictionaryService 0% 86 行)与我的聚合逐项吻合。
- 副作用核查:运行后 `git status --short` 为空;`docs/pipeline/eval-report.md` 被测试再生后与 HEAD 逐字节一致,说明评估输出确定、可复现。
- 判定:222、74.8%、95.9% 三项与预期一致,**通过**。ui 包 0% 不是门限问题(附录 L 只约束推荐算法 ≥80% 与核心 Service ≥60%),但它说明界面层没有任何自动化验证,直接构成 §2.6 的 R1。

### 2.2 T2 合规红线扫描

| 项 | 结论 | 证据(命令输出摘要) |
| --- | --- | --- |
| (a) 密钥泄漏 | 通过 | `.env` 未跟踪:`git ls-files --error-unmatch .env` 报 “did not match any file(s) known to git”,`R/.gitignore` 第 2 行忽略。从未入库:`git log --all --oneline -- .env` 无输出;全历史曾加入的路径 194 个,当前跟踪 193 个,多出的 1 个是已删除的 docker-compose.yml。按值精确匹配(未打印值):`.env` 内两个口令值在 HEAD 与全部 17 个提交中 0 命中。密钥样式(`sk-`、`AKIA`、`ghp_`、`xox`、JWT、PRIVATE KEY)在跟踪文件与全历史 0 命中。仅存的口令字面量是测试夹具口令和 `.env.example` 占位符 |
| (b) “公司电脑”字样 | **发现 2 处** | 字面量出现在 `R/docs/pipeline/delivery-plan.md:120` 与 `R/docs/report-skeleton.md:6`,两处都是红线规则本身的原文引用,不是违规内容。但任务口径是“必须完全不出现”,一个 `grep` 就会命中,须改写(例如改成“不出现公司环境字样”)。README、源码注释、交接包文档 0 命中 |
| (c) 真实个人信息 | 通过 | 跟踪文件中手机号样式 `1[3-9]\d{9}` 0 命中,18 位身份证样式 0 命中,邮箱样式 0 命中。演示数据全虚构:张三、李四、王五、赵六,星图科技、慧眼数据等;4 个演示学号是 12 位虚构编号,与组员真实学号的位数不同。提示:组员真实姓名只出现在 `R/docs/pipeline/delivery-plan.md:4` 和 H/docs 的组员信息文件(team.md、requirements-analysis.md 等),属作业署名信息;`R/docs/implementation-notes.md:9` 写了本机数据目录的绝对路径(含 Windows 账号名,不是姓名) |
| (d) IP 白名单 | 通过(有提示) | 跟踪文件里的 IPv4 样式字符串只有 127.0.0.1(含端口 :3307 18 处、:33060 1 处、:8000 与 :9 各为测试用的假 LLM 地址)和 JDK 版本号 21.0.13.1。交接包文档只有 127.0.0.1(69 处)和 5 处“禁止绑定 0.0.0.0”的说明。`netstat -ano` 实测只有 127.0.0.1:3307 与 127.0.0.1:33060 在监听,3306 未监听;`R/scripts/setup-db.sh:157` 用 `--bind-address=127.0.0.1 --mysqlx-bind-address=127.0.0.1`。提示:脚本与测试夹具创建的是 `'skillmatch'@'%'` 账号(setup-db.sh 第 136-141 行),主机名是通配,目前靠回环绑定兜底;交付后可收紧为 127.0.0.1 或 localhost |
| (e) docker-compose.yml | 通过 | `git ls-files` 的输出经 `grep -ci docker` 过滤后为 0。该文件只存在于历史(459496f 加入,09d5250 删除),内容为环境变量引用,无密钥。提示:仓库里仍有 “Docker” 字样,是技能字典里的 Docker 技能(种子数据)和 GAP-05 的“不涉及 Docker”说明,属有意保留 |
| (f) `.env` 无真实 LLM Key | 通过 | `.env` 只有 3 个键(两个数据库口令、一个大模型开关),没有配置任何大模型 Key,也就无从泄漏;LLM 默认关闭,测试全部使用替身客户端,无真实调用 |

### 2.3 T3 七文件数字口径交叉核对

文件简称:RD = README.md,IN = implementation-notes.md,QA = qa-report.md,EV = eval-report.md,AC = acceptance-cases.md,DP = delivery-plan.md,SK = report-skeleton.md。

一致且属实的数字:

| 数字 | 出现位置 | 实际值(实测) | 判定 |
| --- | --- | --- | --- |
| 222 全绿 | IN、QA、DP、SK | 222(F=0,E=0,S=0) | 一致 |
| 基线 182 + 新增 40 | IN、QA、DP、SK | 222 - 40 = 182 | 一致 |
| MatchEngine 95.9% | IN、DP、SK | 95.9%(306/319) | 一致 |
| service 74.8% | IN、QA、DP、SK | 74.8%(702/938) | 一致 |
| EV-01:P@3=0.333,P@5=0.200,MRR=1.000 | IN、QA、EV、SK | 独立复跑再次生成,逐字节一致 | 一致 |
| 22 张表 | IN、SK | 测试库 22 张 | 一致 |
| 13 个岗位(10 PUBLISHED / 2 DRAFT / 1 ARCHIVED) | EV、SK | 13(10 / 2 / 1) | 一致 |
| 4 名演示学生 | EV、SK | 4 | 一致 |
| Top-1:张三 J01 91.3,李四 J03 83.2,王五 J01 52.0,赵六 J04 81.2 | IN、EV、DP、SK | 实测一致 | 一致 |
| 设计稿“总分 86” | IN(2)、DP(1)、SK(1) | 四处都只作“设计估算”的注记 | 一致 |
| 11.3 手工清单 42 项 | AC、DP | MK 表 42 行(编号 1 至 42 无缺号) | 一致 |
| 19 个主功能页面 | SK(2) | Navigator 19 个路由 | 一致 |

不一致或过时(文档缺陷明细,均为文档问题,数据与代码本身正确):

| 编号 | 位置 | 问题 | 实际 |
| --- | --- | --- | --- |
| D-01 | `R/docs/implementation-notes.md:30`、`:31`;`R/docs/report-skeleton.md:41`、`:49`、`:92`;H/docs/technical-design.md:1365、1376、3172、3223、5294 | 技能数写 69 | **70**。测试库 `SELECT COUNT(*) FROM skills` = 70;`db/seed.sql`、`db/init/02-seed.sql`、`src/main/resources/sql/seed.sql` 三份副本各 70 行;seed 头注释第 14、56 行自述“按 70 个落实”“C.4 技能(70 个)”。成因:HANDOFF #6 写“实际只有 69 个”,P7 文档改写照此把文档统一成 69,而种子是“原表 69 + Pandas = 70”,方向相反 |
| D-02 | `R/docs/implementation-notes.md:62`、`:73`;`R/docs/pipeline/delivery-plan.md:50`、`:72`;`R/docs/report-skeleton.md:41`、`:92` | 分类数写“8 类” | 技能分类 **11** 个,岗位类别 **10** 个(测试库计数;设计文档 L1376 自己写的是“11 个技能分类”)。“8 类”是 P0 计划期未经核实的数字 |
| D-03 | `R/docs/report-skeleton.md:95` | “非 UI 业务码 64.4%”当作现值 | 64.4% 是 182 例基线时点的数字(DP §2.7 引用时标注正确);现为 **75.6%**(2678/3540),全量 33.1%(基线 28.1%) |
| D-04 | `R/docs/report-skeleton.md:98` | “偏差登记 GAP-01..14” | 实际 GAP-01..**15**(implementation-notes §5 共 15 行) |
| D-05 | `R/docs/report-skeleton.md:56` | “splitTechStack 拆分口径(GAP-12)” | GAP-12 是边界限值,与 splitTechStack 无关,属错引 |
| D-06 | `R/README.md:56`、`:57`、`:77`;`R/pom.xml:99`;`R/db/init/03-test-db.sql` 头注释;`R/docs/implementation-notes.md:51` | 仍写“测试库由 03-test-db.sql 创建”“JUnit Assumption 门控,不可达自动跳过” | 与实现相反:`src/test` 下没有任何 assume 调用(grep 0 命中);`DbFixture.java:78` 自建测试库,库不可达即失败;DP §3.8 明令禁止 Assumption 静默跳过;SK 第 46 行写的“数据库不可达即失败不静默跳过”才是对的 |
| D-07 | `R/docs/implementation-notes.md:16` | run 脚本“设 JAVA_HOME → 检查 MySQL → 启动应用” | `run.sh`、`run.bat` 只读 `.env`、设 JAVA_HOME、执行 `mvn javafx:run`,不检查也不启动 MySQL(需先 `scripts/setup-db.sh start`) |
| D-08 | `R/docs/implementation-notes.md:21` | “源码无明文口令” | `DataSeeder.java` 第 42 至 59 行有 6 处演示口令的明文字面量(库内存的是 PBKDF2 哈希)。演示口令是交付演示内容,不算泄密,但这句话不成立 |
| D-09 | `R/docs/pipeline/acceptance-cases.md:48`(AC-19b) | 见 §2.4 GAP-08 | 与代码和测试相反 |
| D-10 | `R/docs/pipeline/qa-report.md:17`、`:116`;`R/docs/pipeline/delivery-plan.md:97` | 纯截图项“11 条” | P5 已把第 27 项改成纯截图,现为 **12** 条(10、11、12、13、14、20、23、27、33、34、38、40);MK 表 42 行里带待办标记的共 **40** 行 |
| D-11 | `R/pom.xml:104` | 注释写“总覆盖 ≥80%、Service 层 ≥60%” | 附录 L 原文是“推荐算法单元测试覆盖率 >= 80%”“核心 Service 测试覆盖率 >= 60%”(technical-design.md:5111-5112)。AC 的 DoD 6 已更正,pom 注释漏改。报告不得出现“总覆盖 ≥80%” |
| D-12 | `H/HANDOFF.md:51`;H/docs/technical-design.md 的 C.4 表;`R/docs/implementation-notes.md:54` | HANDOFF #6 的“已统一为 69”方向相反(见 D-01);C.4 技能表至今没有 Pandas 行(全文只有 L3248、L3271 提到 Pandas),#7 在文档层面未闭合;“完整登记见 delivery-plan §2.3(GAP-01..12)”计数不对,DP §2.3 是 13 行,完整登记在 IN §5 是 15 行 | — |

报告写作口径提示(给 P7,不是缺陷):EV-01 每名学生的相关岗位数都是 1,P@3 的上限是 0.333、P@5 的上限是 0.200,引擎与基线在这个种子上必然持平,评估只证明“可复现、不设阈值”,不能写成算法质量达标;学习路径实际是固定 4 步(见 §2.5 #4);性能数字须注明规模(见 §2.4 附带发现)。

### 2.4 T4 GAP 登记诚实性抽查(登记位置:`R/docs/implementation-notes.md` §5)

**GAP-02(登录失败锁定未实现)—— 属实。** `javap -c -p` 反汇编 `AuthService.login`:空账号分支 `ifnull`、口令校验后 `ifne`、状态分支 `if_acmpne`,没有任何失败计数或锁定逻辑;`src/main` 全量 grep `lockout`、`锁定`、`failed_attempt`、`login_fail` 0 命中;AuthServiceCoverageTest 用例 4 在运行时验证“连错 5 次后正确口令仍可登录”。设计文档本身没有规定锁定,这是测试清单 ST-06 的要求,登记为已知限制的口径是诚实的。

**GAP-08(本地回退不写 llm_logs 与 audit_logs)—— 登记属实,但 AC-19b 用例文字与代码、测试相反。** 实际行为分三种:
1. 未配置或关闭大模型(`LlmService.java:151-153`)—— 返回 LLM-001 本地模板,不写 llm_logs,不写审计。测试 `notReadyFallsBackWithoutAnyLogs`。
2. 已发起远程调用但失败(网络或超时 LLM-002、输出不合法 LLM-003)—— 返回本地模板,**同时写 llm_logs**(状态 FAILED 或 FALLBACK);老师、管理员代生成时再写 AI_ASSIST 审计(`LlmService.java:174-187`、`203-222`)。测试 `networkFailureDegradesToFailedLog`、`invalidOutputDegradesToFallbackLog`。
3. 当日超限(`LlmService.java:156`)—— 抛 ValidationException 明确报错,不给模板结果。测试 `dailyLimitReachedRejected`。

这与设计文档 L3652(审计 detail 记录“成功、降级、失败”)和 L3992(“AI 关闭时只有本地建议……不写审计日志”)一致,主码正确,GAP-08 的裁决成立。不符的是 `R/docs/pipeline/acceptance-cases.md:48` 的 AC-19b:它把“key 失效、超时、超额”都写成“回退不写 llm_logs / audit_logs”,与第 2、3 种相反;它引用的“3995 口径”在设计文档里是组件清单行,与留痕无关(应为 L3652、L3992)。属文档缺陷(保留项 3)。

**GAP-12(边界限值以实现为准,差异已登记)—— 登记与实际不符。**
- “以 ValidationUtils 实际常量为准”不准确:ValidationUtils 类内只有用户名、口令、学号、技能等级、薪资、毕业年份是常量;其余限值是调用点传入的字面量(`JobService.java:218-222`,`StudentService.java:201`、`234-238`、`282-284`、`319-321`、`351-352`,`LlmService.java:139`)。
- “真值表见测试报告”不成立:qa-report.md 没有真值表。真值表只以两种形式存在——ValidationUtilsTest 的 `printTruthTable` 标准输出,和 BrutalInputIntegrationTest 用例 2 的 14 个画像字段断言。岗位侧 5 个字段和 AI 问题长度不在运行时真值表内。
- “与文档数值差异已登记”没有落点:仓库文档里没有任何一处列出设计值与实现值的差异。实测差异(设计 10.4 节 L1559-1570、L3858、L3930 对实现):用户名 4-20 位对 3-50 位;学号 10-20 位数字或字母对 6-30 位纯数字;岗位名称 2-100 对 2-50;岗位描述不超过 5000 对不超过 2000;项目描述不超过 2000 对不超过 500;城市不超过 50 字对不超过 20 字。
- 另有两处设计规则未实现、也未登记:密码“至少 8 位且包含字母和数字”(设计 L1562、L3858)对实现 `^.{8,64}$`(只限长度,`ValidationUtils.java:15`、`30-34`;AC-02 的“弱密码”用例只测 7 位);注册“专业必选”(设计 L3858)对实现专业可空(`AuthService.java:46-70`)。

建议:在 implementation-notes §5 补一张“设计值 / 实现值”对照表,并把这两条补登为 GAP(只登记,不改主码)。

**GAP-15(QA-DEF-004 维持低危、不改主码)—— 基本属实,一处措辞不符。** 属实部分:`savePreference` 不校验类别是否存在(`StudentService.java:344-364`),`createJob` 不校验技能 id 是否存在;BrutalInputIntegrationTest 用例 5 在运行时证实两者落到外键违规后被包装成 DataAccessException,且无脏数据、事务全回滚;主码未改。不符部分:登记写“createJob 传不存在的类别……此两处无前置校验”,但 createJob 对类别**有**前置校验——`validateJob`(`JobService.java:217-226`,createJob 与 updateJob 共用)抛 ValidationException“岗位类别不存在”,JobServiceCrudLifecycleTest 第 250 行有断言。缺校验的只有“savePreference 的类别”和“createJob 的技能 id”。qa-report §5 的表述是准确的,implementation-notes §5 的 GAP-15 一行需照此收紧。登记里的“UI 下拉框约束下不可达”只是静态判断(未实证疑问 U-4)。

附带发现(不在抽查清单内,但关乎诚实性):qa-report 把 ST-01、ST-12 判为 PASS,证据是 StressAndBoundaryTest 的计时断言;该断言在种子规模(约 10 个已发布岗位)下运行,验收用例写的“120 岗位 < 1s”规模没有任何测试覆盖(JobListVolumeTest 的 110 个岗位只测列表分页)。报告引用性能数字时必须注明规模(未实证疑问 U-5)。

### 2.5 T5 HANDOFF 七项已知问题处置核实

| HANDOFF 项 | 登记的处置 | 核实结果 | 判定 |
| --- | --- | --- | --- |
| #2 TransactionManager 包异常 | catch(BusinessException) 先回滚再原样上抛 | `javap -c -p` 反汇编:异常表 22-41 进入 BusinessException 处理块,调用 rollbackQuietly 后 `aload 4`、`athrow`(重抛同一异常对象);SQLException 块回滚后包装 DataAccessException;RuntimeException 块回滚后重抛 | 处置属实 |
| #3 种子与演示脚本不一致 | 种子与 C.7 逐项一致;演示数字以实测为准 | DataSeeder 四名演示学生的专业、技能与等级、项目、实习、证书、求职偏好、授权开关,与设计 C.7 表(L3266-3280)逐项一致;张三 Top-1 = J01 总分 91.3 等四个数字由本次独立复跑再次生成,eval-report.md 与 HEAD 逐字节一致 | 处置属实 |
| #4 学习路径步数 | 按 4-6 步口径(MIN_STEPS=4,差距不足补巩固步骤) | `LearningPathService.java:71` 的 `MIN_STEPS = 4`;生成逻辑是“最多 3 个差距技能,再用优势技能和已掌握技能补到 4 步”,没有上限常量。技能足够时恒为 4 步(StressAndBoundaryTest 断言首屏路径恰为 4 个条目),学生技能总数不足 4 个时才会是 1 至 3 步;“6 步”上界不可达 | 处置属实,措辞需微调 |
| #7 J04 要求的 Pandas 不在技能表 | 69 技能种子含 Pandas(DataSeeder),J04 必需技能可满足 | Pandas 在技能表:`db/seed.sql` 第 99 行(id 36,技能分类 5),由 SchemaInitializer 从 `resources/sql/seed.sql` 加载;J04 的必需技能含 Pandas(权重 2.0);赵六 Pandas 3 级。DataSeeder 只是引用这个技能(第 119 行),不插入字典行;设计文档 C.4 表仍没有 Pandas 行 | 实质属实,归属表述不准 |

附带核实 #6:`H/HANDOFF.md:51` 与 `R/docs/implementation-notes.md:30` 写“库内实际 69”,实测是 70(证据见 §2.3 D-01)。**登记与实际不符。** #1(置信度 0.944,设计文档 L2531 已修正)与 #5(EV-01 不设阈值)与登记一致,不涉及代码。

报告措辞建议(#4):写“固定 4 步(差距技能最多 3 个,不足用巩固步骤补足)”,或保留“4-6 步”并说明上界不会出现,避免答辩时被问“6 步何时出现”。

### 2.6 T6 交付风险清单(按优先级排序)

现在时刻是 2026-12-10 清晨,距硬期限 2026-12-28 23:59 约 18 天半。

| 序 | 风险 | 事实依据 | 谁处理 | 什么时候前必须做 |
| --- | --- | --- | --- | --- |
| R1 | JavaFX 应用从未启动过,界面层零验证 | 开发库 `skillmatch` 实测 0 张表,说明 SchemaInitializer 从未在开发库跑过;ui 包行覆盖 0%(0/4496),根包 SkillMatchApp 0%(0/64);Page 构造时序的 NPE 修复只经过编译和 IDE 诊断,没有运行验证;javafx-maven-plugin 0.0.8 没有缓存在本机 Maven 仓库,首次 `run.sh` 需要联网下载;19 个页面的导航、只读与可编辑模式、对话框都没运行过 | 用户执行走查,PM 待命修缺陷 | 12-10 上午做首启冒烟(确认 3307 实例在跑,`scripts/setup-db.sh status` 可查,未跑则 `start`;再联网执行 `./run.sh` 或 `run.bat`);**12-13 前**完成 19 页首轮走查并修完发现的缺陷,之后复跑 `mvn verify` |
| R2 | 文档里的不实数字会被报告照抄 | §2.3 的 D-01 至 D-12;报告骨架规定“数字从速查包统一取”,而速查包本身有 69、8 类、64.4%、GAP-01..14 四处错 | PM(P7 文档组) | **12-11 前**,必须早于报告起草 |
| R3 | 报告、PPT、PDF 只有骨架 | `R/docs/report-skeleton.md` 只是提纲(104 行,大量待填项);Word 五章、PPT 12 页、PDF 导出都未动笔;评分里报告完整性 20%、设计目标与原则 50%、丰富性 30% | 两名组员 | 12-14 前完成第一至三章(不依赖截图);**12-20 前**全文与 PPT 初稿;**12-24 前**定稿并导出 PDF |
| R4 | 截图与 11.3 手工走查完全依赖用户 | MK 表 42 行里 40 行带待办标记(12 行纯截图,28 行的截图半区未做);ST-08 的界面部分(启动错误画面、断连回调)未验证 | 用户 | **12-15 前**(依赖 R1) |
| R5 | 源码包打包方式有泄漏口令的风险 | 磁盘上有被忽略的 `.env`(含数据库口令)和 `target/`;用资源管理器直接压缩目录会把 `.env` 带进提交物,踩红线 | PM 打包,用户复核 | 打包方式 **12-11 前**定下并写进 P7 清单;**12-24 前**打包;上传前(12-27)复核压缩包内无 `.env` |
| R6 | git 远端未配置,gh 未安装 | `git remote -v` 为空,`gh` 不存在;本地 17 个提交都在 main,无 stash,工作树干净。DoD 9 目前只达到“推送就绪” | 用户提供凭据,PM 执行 | **12-12 前**(仅作备份目的) |
| R7 | 提交规格未完全确认,是否要演示未知 | 已知:优学院,2026-12-28 23:59,每位组员上传 word、pdf、ppt、源码 zip,命名“学号+姓名”,不交视为缺考。未确认(H/docs/requirements-analysis.md:99-106):是否每人一套、两人学号姓名如何组合、是否需要演示视频、报告页数与学期信息。作业要求分析里没有现场演示或答辩要求,但技术设计多处按“答辩流畅”准备 | 用户(并同步组长)向老师确认 | **12-13 前**;若需要演示视频,预留 2 天,12-22 前录完 |
| R8 | GitHub 仓库的内容与可见性 | `docs/pipeline/delivery-plan.md`、`qa-report.md` 含 AI 流水线表述;`delivery-plan.md:4` 含用户真实姓名;历史里有已删除的 docker-compose.yml。无密钥 | 用户与 PM 决定 | **12-12 前**(建议私有仓库;并裁决 docs/pipeline 是否进源码包) |
| R9 | 时间余量 | 关键路径是 R1 到 R4 到 R3。建议里程碑:12-13 界面冻结且截图齐;12-20 报告与 PPT 初稿;12-24 全部材料定稿并试传;12-27 最终检查 | 两名组员 | 按里程碑 |

补充两个小点:`run.sh`、`setup-db.sh` 等脚本在 git 里的文件模式是 100644,从 `git archive` 或新克隆解出后没有执行位,需用 `bash run.sh` 启动,README 可补一句;本机 `mvn verify` 需要 `-Djacoco.*` 变通,截图或录屏演示覆盖率时别忘了带参数。

### 2.7 T7 结论

**有保留通过。** 依据:构建门独立复跑与预期零偏差(222 全绿,service 74.8%,推荐算法 95.9%);六条合规红线中五条通过,其余一条只是红线原文的自引用;核心数字在七个文件间一致且与实测相符;抽查的四个 GAP 没有发现“登记与实际不符且涉及主码”的情况;HANDOFF 四项处置属实。保留项见 §4。

## 3. 阻塞项

无。

## 4. 保留项与风险清单

交付前必须闭合的保留项(9 条):

1. **文档数字口径修正(D-01 至 D-05、D-12)。** 技能数 69 改 70,“8 类”改技能分类 11、岗位类别 10,非 UI 64.4% 改 75.6%,GAP-01..14 改 ..15,修正 splitTechStack 错引与 GAP 指针计数;交接包 C.4 表补 Pandas 行。责任人 PM,**12-11 前**。
2. **README、pom、实现说明里与实现相反的表述(D-06、D-07、D-08)。** “Assumption 自动跳过”照 SK 第 46 行的口径改;run 脚本说明和“源码无明文口令”两处照实改。责任人 PM,12-11 前。
3. **登记文字与代码、测试对齐(D-09,即 AC-19b、GAP-12、GAP-15)。** AC-19b 改为“未配置或关闭大模型时不写 llm_logs 与审计;远程调用失败写 FAILED 或 FALLBACK 留痕;超限明确报错”;GAP-12 补“设计值 / 实现值”对照表;GAP-15 收紧为“savePreference 的类别、createJob 的技能 id”。责任人 PM,12-11 前。
4. **“公司电脑”字面量 2 处改写(T2b)。** 责任人 PM,12-11 前,必须早于任何提交物定稿。
5. **补登未登记偏差。** 密码复杂度规则未实现、注册专业由必选改为可选,登记为 GAP,不改主码。责任人 PM,12-11 前。
6. **JavaFX 首启与 19 页走查(R1)。** 未完成之前,本评审的“通过”只覆盖服务层与算法层,不得据此宣布“可交付”。责任人用户与 PM,12-13 前。
7. **源码包打包方式(R5)。** 用 `git archive -o ../SkillMatch-src.zip HEAD`(只含 git 跟踪文件,不含被忽略的 `.env` 与 `target/`)或等价的排除法。责任人 PM 与用户,12-11 前定方式,12-24 前执行。
8. **git 推送(R6)与仓库可见性裁决(R8)。** 责任人用户,12-12 前。
9. **过程偏差两处,请 PM 裁决。** 其一,qa-report 的截图项计数(11 条)没有随 P5 对第 27 项的更正同步,现为 12 条。其二,DP §1 与 G6 判据写明 P6 由 Opus 评审,本次实际执行模型不是 Opus(见签名行);是否按字面重跑由 PM 决定。

提示项(不构成保留):`'skillmatch'@'%'` 账号主机名是通配,交付后收紧;docker-compose.yml 仍留在 git 历史里(无密钥,无害);报告写作口径三条(EV-01 的指标上限、学习路径固定 4 步、性能数字注明规模),以及报告不得出现“总覆盖 ≥80%”。

未实证疑问(不计为缺陷,走查时留意):

- U-1:`mvn javafx:run` 从未执行,首次启动能否成功未知。
- U-2:19 个页面的界面行为没有任何运行验证。
- U-3:ST-08 的界面部分(启动错误画面、断连回调)未验证。
- U-4:QA-DEF-004 的“UI 下拉框约束下不可达”只是静态判断。
- U-5:“120 岗位 < 1s”的性能规模没有测试覆盖。

## 5. 签名

P6 验收评审 | 模型:glm-5.4[1m](运行环境自报,Claude Code Agent SDK 子代理;非 DP §1 计划表所列 Opus)| 日期:2026-12-10

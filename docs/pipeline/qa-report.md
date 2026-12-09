# SkillMatch P4 测试部门 QA 报告

- 报告日期:2026-12-10(深夜自主推进批次)
- 执行者:P4 测试部门(测试补充与质量复核;只上报,不裁决、不放行)
- 本报告为信息上报:所有判定与建议均交 PM(主会话)复核裁决;缺陷按流程登记 QA-DEF 编号。

## 0. 结论速览

| 项 | 结果 |
|---|---|
| mvn 全量验证 | **Tests run: 222,Failures: 0,Errors: 0,Skipped: 0(BUILD SUCCESS,约 7.2s)** |
| 用例增量 | 182(fbd54f9 修复后基线)→ 222(新增 40,分布于 6 个新增测试类) |
| service 包行覆盖率(GAP-14) | 53.5% → **74.8%**(702/938 行;目标 ≥60%,达成) |
| ST-01..12 判定 | 11 项 PASS(ST-06 按 GAP-02 已知限制口径);ST-08 服务层部分自动化,UI 画面部分归明早人工 |
| 缺陷登记 | QA-DEF-001..003 **撤回**(误报);QA-DEF-004 **维持**(低危,真实) |
| EV-01 稳定性(T6) | 复跑持平:P@3=0.333 / P@5=0.200 / MRR=1.000,引擎与关键词基线逐学生一致 |
| 截图项(T7) | 纯截图项共 12 条(10/11/12/13/14/20/23/27/33/34/38/40)→ 明早人工;自动化半区(①)已由本套件覆盖(2026-12-10 PM 复核更正:P5 把第 27 项改为纯截图后应为 12 条,QA 原计 11 条未同步;AC-21 服务层覆盖说法同步更正见 §7) |

## 1. 新增测试文件与用例(全部通过)

| 文件(src/test/java/com/dgut/skillmatch/ 下) | 包 | 用例 | 覆盖 |
|---|---|---|---|
| service/JobServiceCrudLifecycleTest.java | service | 10 | AC-11/12/20、create/publish/update/archive/delete 全状态机闸门、JOB_PUBLISH/ARCHIVE/DELETE 审计 |
| service/AuthServiceCoverageTest.java | service | 6 | AC-01/02/03(注册/登录全分支)、ST-06、姓名 trim 口径 |
| service/LearningPathGenerationTest.java | service | 5 | BUG-002 回归 + 学习路径生命周期(生成/重生成/历史归档)+ 前置校验 |
| service/ServiceFixRegressionTest.java | service | 7 | BUG-001 回归、wasNull 回归、维护防线、ST-11 事务回滚、SQLException 包装 |
| stress/BrutalInputIntegrationTest.java | stress | 7 | ST-03 边界、ST-04 特殊字符/注入、QA-DEF-004 佐证、幂等口径、日期边界 |
| stress/JobListVolumeTest.java | stress | 5 | ST-09:110 岗位分页无重无漏、排序单调、过滤一致、首屏 <500ms |

验证命令(离线模式;JaCoCo 数据文件重定向规避非 ASCII 仓库路径):

```
mvn -B -o verify -Djacoco.destFile=<TEMP>/skillmatch-jacoco.exec -Djacoco.dataFile=<TEMP>/skillmatch-jacoco.exec
```

夹具红线:仅写 skillmatch_test 库(每条写库语句前 `SELECT DATABASE()` 守卫断言);夹具用户与数据自建自清(`DbFixture.wipeTestRows` + 各类 @AfterAll 直删 t-js-/t-br-/t-vol- 前缀岗位);不触碰种子演示数据;无真实 LLM 调用(沿用 FakeLlmClient 手写替身模式)。

## 2. ST-01..12 判定(T2)

| 项 | 定义口径(11.2/acceptance-cases) | 判定 | 证据(测试类 / 用例) |
|---|---|---|---|
| ST-01 重复生成 | 同一学生连续 50 次 generate → runId 递增、结果可复现、无重复行 | PASS | StressAndBoundaryTest(既有,重复生成与幂等断言) |
| ST-02 并发 | 10 线程不同学生同时 generate + 历史读取 → 0 异常、无死锁 | PASS | StressAndBoundaryTest(既有,并发生成断言) |
| ST-03 边界输入 | 空/纯空格/限值+1 → 明确校验报错,无 SQL 异常泄漏(真值表以 ValidationUtils 为准,GAP-12 已登记差异) | PASS | ValidationUtilsTest(既有 66 用例)+ BrutalInputIntegrationTest 用例 1-2(14 字段 maxLength 真值表逐项 + 边界内放行) |
| ST-04 特殊字符 | emoji/单引号/SQL 片段/`<script>` → PreparedStatement 转义安全,回显不破坏 | PASS | BrutalInputIntegrationTest 用例 3-4(特殊字符全量回读精确相等 + 关键词注入 `%`/`_`/`\`/`'; DROP TABLE jobs;--` 均无结果、jobs 行数不变) |
| ST-05 权限暴力遍历 | 3 角色 × 页签 × 目标全组合与 2.2 矩阵一致 | PASS | AccessServiceMatrixTest(21)+ AccessServiceAdditionalCasesTest(12)+ LearningPathSelfOnlyTest + LearningPathGenerationTest 生命周期 + StudentServiceAdminAuditTest(均为既有 + 本批补强) |
| ST-06 密码暴力 | 连错 5 次后正确口令仍可登录(锁定未实现,GAP-02 已知限制:无隐性锁死副作用) | PASS(已知限制) | AuthServiceCoverageTest 用例 4:两轮 × 连续 5 次错误 → 第 5 次后正确口令均可登录 |
| ST-07 LLM 限额与降级 | 超上限明确报错;key 失效 → 本地回退且核心推荐不受影响(AC-19b) | PASS | 既有 LLM 替身测试(FakeLlmClient 模式;本批未改、全量回归绿) |
| ST-08 数据库故障 | 启动时 3307 不可达 → 可读错误画面;运行中断连 → 可读错误回调;恢复重启 → 正常 | 部分自动化 | 服务层:DaoIntegrationTest + ServiceFixRegressionTest 用例 7(SQLException → DataAccessException 系统繁忙包装);夹具层:DbFixture 不可达即 fail-not-skip。UI 画面(启动错误画面/断连回调)→ **明早人工** |
| ST-09 大数据量 | 100+ 岗位分页/排序正确,首屏 <500ms | PASS | JobListVolumeTest 用例 1-5(110 PUBLISHED:全页遍历 id 集与 SQL 全集相等、越尾页空页 total 不变、id 升降序严格单调、城市/组合过滤与 SQL 计数一致、预热后首屏实测 <500ms) |
| ST-10 算法边界 | 无技能学生/无已发布岗位/无 REQUIRED 技能 → 不崩、可解释(BIZ-006) | PASS | StressAndBoundaryTest(既有边界用例)+ JobServiceCrudLifecycleTest 用例 3/4(createJob BIZ-002 与 publishJob BIZ-002 双闸门) |
| ST-11 事务完整性 | 代维护(画像子项 + PROFILE_MAINTENANCE 审计)中段失败 → 同事务全回滚 | PASS | ServiceFixRegressionTest 用例 6(手工制造中段失败,数据与审计同回滚)+ 用例 7(异常包装)+ DaoIntegrationTest(既有) |
| ST-12 性能门限 | 推荐 <1s、匹配详情 <200ms、列表首屏 <500ms | PASS | StressAndBoundaryTest(既有计时断言)+ JobListVolumeTest 用例 5(<500ms) |

## 3. fbd54f9 三处修复的回归测试(T3,此前无测试覆盖)

| 修复 | 回归口径 | 结果 |
|---|---|---|
| BUG-001 StudentService.saveExperience 实参错位(修复前 description 进 start 槽、startText 进 end 槽、endText 进 description 槽,DATE 列收文本必 SQL 失败) | 本人与管理员两条维护路径的 insert/update 全部成功,库内 company/position/start_date/end_date/description 回读逐字段一致 | ServiceFixRegressionTest 用例 1-3 PASS |
| wasNull(StudentDao.map 把 graduation_year 为 NULL 误读成 0) | NULL → 档案读回 null;非 NULL → 读回真实年份(对照) | 用例 5 PASS(读 null 与读 2028 双向断言) |
| BUG-002 generateFromLatest 事务内回读读不到未提交行 | 修复后双学生场景生成成功、items 落库可回读 | LearningPathGenerationTest 用例 1-3 PASS |
| 附加防线 | 代维护角色门槛(AUTH-004)/跨学生经历 id(requireOwnExperience VAL)/空值与日期倒序 VAL | 用例 4 PASS |
| 附加:ST-11 回滚 | 代维护中段失败 → 经历数据与 PROFILE_MAINTENANCE 审计同回滚 | 用例 6 PASS |
| 附加:异常包装 | 原生 SQLException → DataAccessException("系统繁忙") | 用例 7 PASS |

## 4. GAP-14 service 包覆盖率(T4)

口径:`target/site/jacoco/jacoco.csv` 按 PACKAGE=com.dgut.skillmatch.service 聚合行覆盖(LINE_COVERED / (LINE_COVERED+LINE_MISSED))。

- **基线(53.5%)→ 本批后:74.8%(702/938 行)**,≥60% 目标达成。

| 类 | 本批后行覆盖 | 说明 |
|---|---|---|
| AuthService | **100.0%**(44.8% →) | 本批补登录/注册全分支 |
| JobService | **100.0%**(14.5% →) | 本批补 CRUD/状态机/审计 |
| LearningPathService | **79.8%**(47.3% →) | 本批补生成/归档/查询路径 |
| StudentService | 85.5% | 既有 + BUG-001 回归补强 |
| RecommendationService | 89.3% | 既有 |
| JobInterestService | 98.2% | 既有 |
| AccessService | 97.1% | 既有 |
| UserService | 100.0% | 既有 |
| DashboardService | 0%(74 行未覆盖) | UI 数据看板聚合服务,DoD 未列单独阈值;遗留疑问 §8-2 |
| DictionaryService | 0%(86 行未覆盖) | 字典/种子数据服务,启动装配路径;遗留疑问 §8-2 |

## 5. 缺陷登记(QA-DEF)

### QA-DEF-001..003 —— **撤回(误报,教训留档)**

- 前一晚静态读码时,Read 显示 JobService 三处状态闸门条件疑似"反转":
  updateJob 的 `== DRAFT` 应为 `!= DRAFT`、archiveJob/deleteJob 的 `canTransitionTo` 前疑似漏叹号,据此登记 QA-DEF-001/002/003,并按"实际行为"(翻转口径)写了一版生命周期断言。
- **字节码核验推翻该结论**:`javap -c -p target/classes/.../JobService.class` 反编译显示——
  updateJob `58: if_acmpeq 73`(DRAFT 时跳过 throw → 实为 `!= DRAFT` 才抛);
  archiveJob `61: ifne 76`(canTransitionTo 为真跳过 throw → 实为 `!can` 才抛);
  deleteJob `58: if_acmpeq 73`(同 updateJob 语义)。
  三处条件全部正确:仅 DRAFT 可编辑可删、PUBLISHED→ARCHIVED 单向,与 8.2 状态机一致。
- **根因**:本机显示层(Read/Grep 结果)会偶发丢失 `!` / `!=` 否定运算符(与已知的 `return` 关键字丢失同族显示缺陷)。显示内容只是磁盘内容的子集,缺失否定词后条件读起来正好反转。
- **处置**:QA-DEF-001..003 全部撤回;JobServiceCrudLifecycleTest 用例 5/6/7 已改按正确状态机行为断言(DRAFT 可编辑可删、PUBLISHED→ARCHIVED 成功 + JOB_ARCHIVE 审计、非 DRAFT 删除 BIZ-003 拒且行保留),mvn 222 全绿即为其回归证据。主码零改动。
- **教训**:静态读码得出的"疑似缺陷"必须以字节码/编译/运行实证为准;QA 报告对其证据链标注"显示层不可信时以 javap/实证为准"。

### QA-DEF-004 —— 维持(真实缺陷,低危)

- 现象:savePreference 传入不存在的 preferredCategoryId(999_999)、createJob 的技能列表传入不存在的 skillId 时,外键违规被包装为 `DataAccessException("系统繁忙,请稍后再试")`,而非友好的 VAL 存在性文案。
- 佐证(实证):BrutalInputIntegrationTest 用例 5 全 PASS——upsertSkill 技能不存在 → VAL"技能不存在"(对照,StudentService 有前置校验);savePreference 类别 999_999 → DataAccessException 且 career_preferences 无行落库;createJob 幽灵技能 → DataAccessException 且事务全回滚(jobs 无 t-br- 残留行)。
- 影响:不崩溃、无脏数据、无信息泄漏,仅文案不友好(用户侧表现为"系统繁忙")。
- 建议:交 PM 裁决——是否在 JobService.createJob / StudentService.savePreference 增加前置存在性校验(与 upsertSkill 对齐);维持现状亦可接受(低危)。

## 6. EV-01 稳定性复核(T6)

- 本批复跑(`mvn verify` 全量,含 Ev01EvaluationTest 再生成 docs/pipeline/eval-report.md)后,逐学生指标与上一轮基线**完全持平**:
  引擎:P@3=0.333 / P@5=0.200 / MRR=1.000;关键词基线同值;相关岗位数每人 1;4 名参评学生纳入口径不变。
- Top-3 明细逐条一致(总分/必需命中数字无漂移),说明推荐引擎在种子数据不变时输出确定性、可复现。
- 说明:eval-report.md 由 Ev01EvaluationTest 每次运行覆盖式再生,本轮数字与基线一致即"无漂移"结论;不设质量阈值(按规格)。

## 7. 截图项可行性评估(T7)

- 纯截图项(MK 表 ② 单标签,共 12 条:10/11/12/13/14/20/23/27/33/34/38/40——P5 PM 核销把第 27 项改为纯截图后更正,原计 11 条)全部为 UI 查看类操作(推荐列表/匹配详情/看板/管理界面等)。
- 深夜无人值守场景下**自动化截图不可行**:JavaFX 桌面应用需要真实显示器与会话,无头模式不保证渲染;启动交互式应用并截图的无人值守链路风险(卡启动/焦点/分辨率)大于收益。
- **结论**:该 11 条按 MK 表既定口径归"明早人工";本批不做任何无人值守 UI 自动化尝试。
- 对应的自动化半区(①)已由本套件覆盖:AC-01/02/03/05/06/10/13/14/15/18/20/23/25 的服务层数据口径 + mvn 222 全绿 + 覆盖率 74.8%(AC-21 服务层覆盖系本报告原表述夸大,PM P5 核销更正:DictionaryService 0% 未自动化,该 AC 归明早人工——本行已按更正修订),MK 表 41("控制台无 SQL 异常")/42("数据库无脏数据")两项 ✅ 复核通过。

## 8. 遗留疑问(交 PM 裁决)

1. **QA-DEF-004 处置**:是否为 createJob/savePreference 增加外键存在性前置校验(见 §5)。
2. **DashboardService(74 行)/ DictionaryService(86 行)0% 覆盖**:DoD 只约束 service 包聚合 ≥60%(已达成 74.8%);这两个类分别属 UI 看板聚合与启动字典装配,是否值得补集成测试由 PM 权衡(补测空间约可将聚合推至 ~97%)。
3. **ST-08 的 UI 部分**:启动错误画面与运行中断连回调属 JavaFX 层,归明早人工;若人工验证发现问题再登记新 QA-DEF。
4. **夹具用户名口径**:AuthService.register 的用户名正则 `^[A-Za-z0-9_]{3,50}$` 不允许连字符,与夹具 `t-` 前缀约定冲突;AuthServiceCoverageTest 采用 `tauth` 前缀 + 类内自清(wipeAuthFixtureRows,BeforeAll/AfterAll 各清一次)。若后续把该口径泛化进 DbFixture,请同步本测试类注释。
5. **本机显示层缺陷**:Read/Grep 偶发丢失 `return` 与 `!`/`!=`(本批两次实证,§5 教训)。凡后续会话读码判断主码逻辑,请以字节码/编译/运行实证为准;本批所有"主码缺陷"结论均已经过字节码或运行实证复核。

## 9. 红线自查

- 未修改任何主码(src/main/java 零改动)、未修改任何既有测试文件、未修改 pom.xml 与共享层;本批改动仅限上述 6 个新增测试类 + 本报告文件。
- 无任何 git 提交/分支/暂存操作(仓库由 PM 统一提交)。
- 测试仅写 skillmatch_test(127.0.0.1:3307),全部写库语句前有 SELECT DATABASE() 守卫;未触碰任何非测试数据、未 DROP/TRUNCATE 任何表;未触碰系统级 MySQL 服务。
- 口令/API Key 均取自 .env(EnvLoader);本报告不含 .env 内容;演示口令口径见 README。
- 无真实大模型 API 调用(全部 FakeLlmClient 手写替身)。
- 全部演示数据为测试夹具自建虚构数据,与真实环境无关。
# SkillMatch 学生能力画像与人岗智能匹配平台

[商业试点：岗位对比与准备建议](docs/commercial-complement.md) · 当前仅隔离验证，尚未开放公网。

《Java 程序设计》期末作业 —— 学生能力画像与人岗智能匹配平台。
技术栈:Java 21 + JavaFX 21(UI)+ MySQL 8.4(JDBC + HikariCP 连接池)+ Maven(便携版 3.9.9,Wrapper 备用)。

## 内测：空名单下一步、私人练习记录、七日验收

- 同方向名单为空时，从本轮原有岗位和生成快照提取一项优先行动，列出关联岗位；不篡改资料、不放宽硬门槛、不补造推荐。
- 学生可在明确的练习/作品建议上开始[个人七日记录](docs/action-journal.md)。它由学生本人填写，不上传作品、不自动更新技能、也不等于外部核验。旧库不自动启用。
- [E2 离线评测](docs/e2-pilot.md)把「120 秒内说对首步及依据」和「七天内提交且独立核验通过」分开计数；不汇出应用记录、不把未回报当失败、不宣称已招募或真实效果。

## 核心内测：有依据的推荐和行动建议

- [按意向筛选](docs/intent-shortlist.md)区分同方向、待核对、偏好不同和已知条件冲突，证据少时允许短名单为空。仅整理本次 v3 候选，不补造岗位、不改变分数，也不替换默认排序。
- [单岗位行动建议](docs/action-guidance-protocol.md)以生成推荐时的证据为准：阻碍或缺失先核实，明确的技能差距再练习；练习说明要保留的作品及可复查结果，不是雇主考题或录用承诺。
- 多岗对比把同一练习能对应的岗位逐条列出；条件不符或尚未核实的不计入覆盖。保留未填技能、其他差距与原有分数。
- [合成对照与真实评估口径](docs/decision-contract-results.md)报告分组与覆盖，不把通过规则测试当成真实匹配精度。真实相关性与实际完成率仍需独立盲评及用户跟踪。

## 国内招聘来源与演示数据边界

- [国内招聘来源索引](docs/source-index.md)在独立 MySQL 库记录互联网、机器人、制造业的官方引用、核验时间及已知报名窗口。渠道、公告及单岗分别计数；索引不复制招聘正文，不进入正式岗位、投递或推荐。
- [台北开放数据验证](docs/tw-research.md)保留开放许可、原始更新字段与截止日，仅存独立研究库。它既不是大陆招聘库存，也不进入推荐。
- 桌面演示模式继续展示课程合成数据并明确标注。受管模式在启动时遇到已标记 `SEED` 的岗位会提示改连干净的独立库，不删除任何记录；非种子记录也不能仅凭来源字段视为真实招聘。

## 内测：任务式技能、真实岗位快照与独立盲评

- 学生优先看到能做什么、建议展示的作品或核对动作。系统练习不是雇主原话；等级等原始依据可展开查看，推荐分数和默认排序不变。
- [真实岗位快照](docs/curated-snapshot.md)记录德国 Karriere.NRW 的开放授权、岗位出处和时效。四条真实记录经隔离 MySQL 验证，地点冲突的一条待核对，其余也只供内部研究；未进入生产岗位库或学生推荐。
- [人工盲评](docs/human-review.md)提供离线匿名分卷、一致率、分歧仲裁与评测复现。小样本材料预审不含模型排序，目前无真人回卷，不用于证明准确率。

## 后端内测：推荐证据、授权岗位与高峰保护

- 默认 v3 分数和顺序不变。新生成的推荐可核对学历、毕业年份、专业与必需技能，区分档案不符、未填写及自评差距。学生可选用[条件优先](docs/requirements-first.md)，只对本次已经入榜的名单分层，不是录用概率或已证实的命中率提升。
- [授权岗位同步](docs/intake.md)将每日快照按来源保存，记录收据、去重、拒绝原因和失效，并把符合初筛的结果分开待审。迁移和调度默认不启用；[人工复核](docs/intake-review.md)只创建封存草稿，不会对学生或目录 API 发布。
- 独立岗位目录有有界读库队列，繁忙时提示重试而不是堆积请求。[压力测试与原始数值](docs/catalog-capacity.md)针对云端隔离环境和合成岗位，不代表全站容量。
- [后端架构和数据验收口径](docs/backend-evidence-gates.md)区分已实测、未观测和上线目标。桌面直连、真实岗位授权、真实用户排序相关性和生产流量均不能用本轮测试代替。

## 上线准备：岗位发现、补评与独立数据库后台

- 学生可按岗位、技能、职责和薪资浏览，快速预览、收藏或比较岗位；岗位库保留当前会话的筛选和翻页状态。
- [补评向导](docs/e1-guidance.md)用最多两道试答展示证据排序覆盖率；结果不写入个人档案，当前默认 v3 排序不变。
- 管理员从工作台打开[数据库监控](docs/admin-database-monitor.md)独立窗口，查看实际 MySQL 的健康状态、表结构和聚合计数。此窗口不执行写操作，不显示求职者明细。
- [只读岗位 API 试点](docs/catalog-pilot.md)可从同一 JAR 启动独立服务并读取已发布岗位；仅监听回环地址，不是可公开部署的招聘后端。受管生产库、用户认证及桌面端迁移不在本轮验收范围内。

## 校招试点迭代：先比较，再准备

- 学生在岗位库选择 2–3 个在招岗位，查看[岗位对比与共性补缺](docs/job-comparison.md)。结果仅在本次会话显示，不代投。
- 正式推荐默认使用 [E1 技能证据](docs/e1-evaluation.md) 和图谱综合排序。技能分区间基于全量已发布岗位和同次画像计算，仅保存入榜岗位的汇总，不改变综合分次序。岗位未列必需技能，或超过一半必需技能未填时，技能分显示“暂不评分”。“核对更多岗位技能”中的临时补评不写入画像或历史。
- 仅启用中的管理员可在“审计与 AI 用量 → 推荐设置”查看、保存全局推荐策略。保存进入审计，全员下次生成时生效。历史按原记录展示，不重算。学生和辅导员没有指定算法的入口或权限。
- 升级：本机 demo 库启动时幂等补建 recommendation_policy；已有受管库请管理员先在目标库执行 [增量迁移](src/main/resources/sql/recommendation-policy.sql)，仅需此脚本，不要执行重置脚本。无配置行时采用 E1。recommendation_runs.algorithm_version 保留实际综合分引擎；E1 对应的入榜记录另有 recommendationPolicy 及 skillEvidence 快照。
- 权限边界：本项目是桌面应用直连数据库，权限校验在应用服务层；不要向普通用户分发数据库凭据。若需要防止修改客户端后直接访问数据库，应在受控服务端执行鉴权和数据库操作。
- 青空求职线的岗位详情与个人档案延伸为窄窗口可用的工作页面；岗位动作、必需/优先技能和授权管理分开呈现。
- [产品需求与市场调研](docs/market-pilot-prd.md)记录范围和验收；[独立测试报告](docs/qa-market-acceptance.md)记录缺陷、复测和证据，[技术迁移设计](docs/market-release-architecture.md)记录对外试点和公网放行条件。当前仍是隔离内测版本。

## 内测分支：启动体验、求职进度与匹配改进

- 原创动画风格登录页、带真实连接状态的 3D 纸飞机启动页，以及可滚动的工作区。低兼容环境使用简化动效，不为播放开场而延迟进入。
- 学生从岗位详情记录投递、面试、录用与跟进日期。这是[个人求职进度台账](docs/application-tracker.md)，不会向企业发送简历。
- [匹配改进与验收](docs/matching-evidence.md)说明复合技能、技能别名和可解释建议的修正。v3 仍是默认版本，因为 v4 没有通过既定排序门槛。
- 从 [发布检查单](docs/release-readiness.md)选择本机试用或托管测试库，完成配置后在 Windows 用 `run.bat` 启动。JavaFX 桌面客户端仍直连 MySQL，新增的只读岗位 API 还未替代这条链路。两者均仅用于隔离内测，不面向公网发布。

## 文档索引与当前状态

| 文档 | 说明 |
| --- | --- |
| `docs/algorithm-design.md` | **推荐算法设计 v2.0（Windows 安全基线）**：纯算法、无需环境即可落实；含精确公式、边界、置信度修正、30 组评估、黄金用例、实现步骤 |
| `docs/algorithm-design-v3.md` | **GraphSkill Match v3.0（图谱特征组件）**：技能图谱 + 个性化 PageRank + 最小成本学习路径 + 反事实解释 |
| `docs/algorithm-design-v4.md` | **SkillMatch LTR v4.0（主创新）**：多路召回 + 35 维特征 + Pairwise LTR + 校准 + MMR 重排 + 归因/反事实 + 服务化；含合成数据、Java 实现、评估、演示脚本 |
| `docs/advanced-features.md` | **高级求职功能 Demo 设计（免费）**：简历诊断、竞争力分析、岗位竞争度、简历导出、岗位订阅；含评分公式、PII 脱敏、模拟同伴池、权限与审计 |
| `docs/assignment-compliance.md` | **作业合规性检查**：逐条对照作业要求、评分权重、选题对应关系、交付缺口、提交优先级 |
| `docs/final-optimization-plan.md` | **最终优化方案（2026-12-11）**：最新代码缺陷与 bug、功能优化、V3/V4 算法执行计划、可直接执行的 UI 优化方案、时间表与验收 |
| `docs/optimization-plan.md` | **优化与提交计划**：P0/P1/P2 任务、负责人、验收标准、时间表 |
| `docs/code-review-2026-12-10.md` | **代码审查与模拟验收报告**：构建、222 测试、覆盖率、算法/数据库/权限/LLM/UI/交付材料审查 |
| `docs/implementation-notes.md` | 实现说明、偏差登记、测试与验收结果 |
| `docs/report-skeleton.md` | Word 报告与 PPT 骨架 |
| `docs/pipeline/` | 验收用例、QA、评估、交付流水线记录 |

**当前状态（2026-12-11）：**

- 代码实现完成，`mvn package` 成功，`mvn test` **484 例全绿**（P8 基线 371 + P9 版本体系/缺陷修复/v4 闸门/核心不变量 113；2026-12-10 代码审查快照时为 222 例）；
- 推荐算法四版本并存：v2.0 安全基线（张三 91.3/J01、李四 83.2/J03、王五 52.0/J01、赵六 81.2/J04 逐位不变）、v2.1（缺口惩罚 + MMR + 反事实）、v3.0（技能图谱 + PPR + Dijkstra）、v4.0（多路召回 + 35 维特征 + Pairwise LTR + Platt 校准 + MMR + 归因/反事实 + 模型回退）；
- **E1 的综合分引擎按预注册闸门取 `3.0`**（`docs/pipeline/p9-requirements.md` §5）：v4 G1 未过（EV-02 nDCG@5 0.9852 < v2 1.0000）、G2/G3 通过，v3 自身验收通过；实测报告 `docs/pipeline/eval-report-v4.md`。v4 的训练与评估数据为**合成数据（课程级模拟）**，非真实招聘数据；
- 仅管理员能调整策略；v4 模型缺失/损坏按 v3 → v2 降级，任何一级失败都不让推荐失败；
- **提交材料已完成**：报告 Word/PDF、汇报 PPT、源码包四件套已备齐（2026-12-11 按 484 例与四版本口径刷新，报告含 18 张 GUI 截图，见下方 P8-C 条目）；
- **P0 缺陷 4 项已全部关闭**：密码首尾空格、置信度经历完整度、GUI 未验收、报告材料未完成——均已随 P8-A..P8-F 各阶段解决（流水线见 `docs/pipeline/p8-requirements.md`）；
- **P9 应用整改（2026-12-11）：D-01/02/03/07/08 缺陷修复、F-01 审计与 AI 用量页、F-03 简历导出、F-04 岗位订阅、F-06 CSV 导出、UI 全量「公司」→「用人单位」、推荐页展示匹配依据与提升建议。**
- **合规检查（2026-12-10）：选题不背离作业要求，当时交付状态不符合作业要求；所列缺口（GUI 截图、报告/PDF/PPT、源码包）已于 2026-12-11 全部补齐（P8-C/P8-F），v3/v4 与高级功能作为加分项。**
- **P8-D 高级求职功能三件套（2026-12-11 快照）：简历诊断、竞争力分析、岗位竞争度已落地，三件套共 98 例测试（开发 62 + QA 补测 36）；模拟口径、免费本地计算（不宣称真实竞争数据），详见下文「高级求职功能 Demo」专节与 `docs/implementation-notes.md` §4.7。**
- **P8-C GUI 截图（2026-12-11 快照）：18 张应用截图落地 `docs/screenshots/`（统一 1280×780，`ScreenshotHarness` 程序化驱动真实 UI 生成 + 像素级自查 18/18 通过）；P9 合并后已用同一 harness 重拍。**
- **P8-F 交付物（2026-12-11 快照）：报告 Word/PDF、汇报 PPT、源码包四件套；P9 收尾后重新生成，源码包由本仓库 `git archive` 导出。**

## 功能概览

- 三种角色:学生、就业指导老师、管理员;权限矩阵见技术设计 2.2/2.4/11.2。
- 学生:能力画像(技能雷达/项目/实习/证书)、求职偏好、岗位浏览、智能推荐(综合分与技能核对)、匹配详情(含算法洞察)、学习路径、AI 求职助手(本地降级)、岗位订阅提醒、简历导出(Markdown/HTML)、岗位库与推荐历史 CSV 导出。
- 老师:数据看板 + 已授权学生的画像/推荐/学习路径/AI 辅导(全部走授权与审计)。
- 管理员:数据看板、岗位管理、技能/专业/类别字典管理、用户管理、收藏与意向(只读)、审计与 AI 用量查询与导出。
- 高级求职功能 Demo(免费,P8-D):简历诊断、竞争力分析、岗位竞争度——模拟口径(4 名演示学生 + 固定种子合成同伴),全程本地计算;详见下文专节。

## 高级求职功能 Demo(免费,P8-D)

`docs/advanced-features.md` 三件套的落地实现。全部本地计算、免费、模拟口径:不宣称真实竞争人数/真实薪资/真实用户对比,同伴与竞争数据一律标注「模拟」;推荐主算法零改动(推荐黄金数字保持),不接大模型(LLM 改写设计预留、默认关闭)。

- **简历诊断**(学生本人;老师经学生工作区只读+审计):粘贴简历 → 五类脱敏(手机/邮箱/身份证/姓名/学号)→ 段落识别与技能抽取(内置中文别名词典)→ 六维打分(结构/关键词/证据/表达/格式/岗位契合)+ 正向建议与量化改写示例;落库只存 SHA-256 哈希与脱敏文本,不存原文。
- **竞争力分析**(学生/老师/管理员):专业/方向/年级筛选 + 目标岗位 → 综合竞争力分、「超过 X% 的模拟同伴」百分位、六维雷达、优势/差距/建议;同伴池 = 4 名演示学生(真实画像)+ 120 名固定种子合成同伴(模拟),样本不足如实标注。
- **岗位竞争度**(岗位详情页「竞争分析(模拟)」卡片,所有登录用户):竞争指数(匹配率 30% + 平均覆盖 25% + 最高覆盖 20% + 技能稀缺度 15% + 薪资吸引力 10%)、匹配候选人比例、热门技能、同类薪资中位数对比与建议;「你的覆盖率/排名」仅学生本人可见。

测试:P8-D 三件套共 98 例(开发 62 + QA 补测 36),当时全量 371 例全绿;P9 收尾全量为 484 例全绿。实现口径与偏差登记见 `docs/implementation-notes.md` §4.7 / GAP-19..23。

## 上线前检查

这是 JavaFX 桌面客户端。演示模式会创建虚构数据和公开演示账号，不能接入真实招聘数据。受管模式只检查数据库结构，不会自动建表或创建演示账号。两种模式的准备方法、验证脚本、升级与回退步骤见 [发布检查单](docs/release-readiness.md)。

## 环境要求(不安装系统软件)

| 组件 | 要求 | 说明 |
| --- | --- | --- |
| JDK | 21(Adoptium 便携版即可) | 优先 `tools/jdk-21`(项目外目录);缺失时 run.sh 依次回退 `JAVA_HOME`、系统 PATH 的 `javac`(跳过旧版与不完整的 JDK) |
| Maven | 便携版 3.9.9(`tools/maven`,项目外目录,run 脚本自动引用) | 无需系统安装 Maven;本地仓库用用户默认 `~/.m2`(本机已预热,走 aliyun 镜像);无 `tools/` 目录时 run 脚本自动回退 `sh ./mvnw`(Maven Wrapper,不要求执行位) |
| MySQL | 本机已有的 MySQL 8.x 二进制(不装新) | 用 `scripts/setup-db.sh` 起独立实例,只监听 `127.0.0.1:3307`,不碰系统服务(如 MySQL80)与其 3306 端口、不碰它们的数据 |
| 网络 | 首次构建需要访问 Maven Central | 之后可离线 |

## 快速开始

```bash
# 1) 配置口令(随机生成两个口令填入;详见 .env.example 注释)
cp .env.example .env

# 2) 启动本地独立 MySQL 实例(首次自动建数据目录+建库+建账号,实例保持运行)
bash scripts/setup-db.sh init    # 首次在 Windows Git Bash 执行;已有实例用 start

# 3) 启动应用(首次启动时应用内 SchemaInitializer/DataSeeder 自动建表与种子数据)
bash run.sh                      # JDK/Maven 自动按回退链查找;帮助:bash run.sh --help
                                 # Windows 下也可双击/执行 run.bat

# 4) 用演示账号登录(见下表)

# 5) 用完停止数据库
bash scripts/setup-db.sh stop    # 下次用 bash scripts/setup-db.sh start 再启动
```

数据库实际数据目录:项目路径为纯 ASCII 时在 `../tools/mysql-data/`;项目路径含中文(如本仓库所在目录含“测试”二字)时自动放在用户主目录 `~/skillmatch-mysql-data/`(MySQL 在 Windows 按 ANSI 代码页解析路径,中文项目路径会截断导致实例无法启动,故移到纯 ASCII 路径)。升级前先用旧版停止该实例并备份整个数据目录，不要直接删除。

### 演示账号(DataSeeder 生成,口令仅用于本机种子数据)

| 账号 | 口令 | 角色 |
| --- | --- | --- |
| `admin` | `Admin@123` | 管理员 |
| `advisor` | `Advisor@123` | 就业指导老师 |
| `student01` … `student04` | `Student@123` | 学生 |

## 运行测试

```bash
sh ./mvnw test                    # 也可使用系统 Maven 3.9+
bash scripts/check-release.sh     # 独立测试实例：脚本回归、SQL 同步、clean verify 和制品检查
```

- 单元测试无需数据库;集成测试连 `127.0.0.1:3307` 的 `skillmatch_test` 测试库(由测试夹具 DbFixture 自建并守卫;`db/init/03-test-db.sql` 仅供手工初始化备用);
- 集成测试 fail-not-skip:测试库不可达时测试直接失败(不静默跳过、不标记 skipped);
- 3307 实例在跑时(`bash scripts/setup-db.sh status` 可查)集成测试全量执行。

## 打包与离线运行(fat jar,P8-B)

```bash
# 打包(跳过测试;产物在 target/)
mvn -B package -DskipTests

# fat jar(Main-Class=com.dgut.skillmatch.Launcher):免 Maven 构建,仅需本机 java 命令即可直接运行
(
  source scripts/load-env.sh && sm_load_env .env && sm_check_passwords || exit 1
  unset SKILLMATCH_DB_ROOT_PASSWORD
  java -jar target/skillmatch-1.0.0-shaded.jar
)
```

- fat jar 为 JavaFX 21 非模块化 shade(JavaFX 不能 shade 成模块化 jar):`Launcher` 不继承 `Application`,由 `Application.launch` 拉起主类,`META-INF/services` 按 `ServicesResourceTransformer` 合并;
- 既有 `target/skillmatch.jar`(thin jar,无 Main-Class,供 `mvn javafx:run` 等原流程)保持原用途不变,fat jar 以 classifier=`shaded` 附加;
- 口令仍只从环境变量读取,启动前先加载 `.env`,不要把口令写进任何 jar。

## Docker Compose 数据库(可选,P8-B)

```bash
docker compose up -d --wait   # 首次启动自动执行 db/init/ 下 01/02/03 初始化脚本
docker compose down      # 停容器(数据保留在 ./.docker/mysql；这是宿主机目录，-v 也不会删除)
```

- `docker-compose.yml`:mysql:8.4 容器(容器名 `skillmatch-mysql`),端口只绑 `127.0.0.1:3307`,口令全部读 `.env` 的 `SKILLMATCH_DB_*` 变量(compose 自动加载同目录 `.env`,文件内无明文口令);
- 与 `scripts/setup-db.sh` 的本地实例二选一(同为 127.0.0.1:3307,不与系统 MySQL 的 3306 冲突,不动系统服务);
- 需 Docker 环境;本机未装 Docker,此路径在本机未验证,不影响其余启动方式。

## 目录结构(节选)

```text
skillmatch/
├── pom.xml                 # Java 21 / JavaFX 21 / JUnit 5 / HikariCP / Jackson
├── mvnw / mvnw.cmd / .mvn/ # Maven Wrapper(distributionUrl 固定 Maven Central)
├── run.sh / run.bat        # 读 .env → JDK/Maven 回退链(run.sh --help 可查)→ mvn javafx:run
├── scripts/
│   ├── setup-db.sh         # 本地独立 MySQL 实例(init/start/stop/status)
│   └── sync-sql.sh         # db/schema.sql+seed.sql → db/init/ 与 resources/sql/
├── db/                     # schema.sql / seed.sql / init/(01-03)
├── docker-compose.yml      # 可选:mysql:8.4 容器数据库(口令读 .env,需 Docker)
├── .env.example            # 环境变量样例(真实 .env 不提交)
└── src/
    ├── main/java/com/dgut/skillmatch/   # config/database/exception/model/
    │                                     # repository(DAO)/service/recommendation/
    │                                     # llm/ui/util 分层
    ├── main/resources/     # fxml/ css/ sql/ app.properties
    └── test/java           # 11.2 全部用例(单元 + 集成,fail-not-skip)
```

## 配置说明

- `src/main/resources/app.properties` 只放非敏感配置;数据库口令从环境变量读取(`${ENV:默认值}` 展开由 `AppConfig` 实现);
- `.env` 由 run 脚本在当前进程读取(Bash 使用 `scripts/load-env.sh` 逐行读取，Windows 用 `run.bat`),不写 shell 配置文件、不进命令行参数;
- [DeepSeek 使用说明](docs/deepseek.md)：管理员在「AI 服务配置」保存一次密钥并启用；学生和老师只核对预览并确认发送，不接触密钥。「本地建议」不联网。

## 常见问题

- **端口冲突**:`netstat -an | grep 3307` 查占用;本项目实例固定 `127.0.0.1:3307`,系统 MySQL 的 3306 不受影响;
- **首次构建慢**:Maven 第一次下载依赖到用户主目录 `~/.m2/repository`(约几十 MB),之后离线可用(本机已预热则直接离线);
- **中文路径报错**:MySQL 数据目录已自动放主目录,若仍异常参考上文"数据目录"说明;
- **克隆/解压后启动**:仓库内脚本文件模式为 100644(无执行位),用 `bash run.sh` 启动(JDK/Maven 按上文回退链自动查找,`mvnw` 由 run.sh 以 `sh ./mvnw` 调用,同样不要求执行位);`run.bat` 不受影响。
- **忘记 root 口令**:请先确认实例、检查受控配置与备份，再走管理员恢复流程，不要删除数据目录。

## 安全与合规说明

本机演示账号、档案和测试岗位不代表真实求职或招聘结果。数据库口令和 AI 密钥不要写进代码、文档或交付包。外发内容已按字段筛选并做常见隐私遮盖，请在每次确认前人工核对；调用日志不记录提示词、回复或密钥。

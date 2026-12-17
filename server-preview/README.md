# 本人岗位对比：离线身份与授权验证

这里验证一件事：**只有本人有权查看，并且整批数据仍获准用于对比时，才返回选中的岗位。** 即便签名正确，教师、管理员、机器身份和受托人也不能代看。未通过时统一返回空列表，不说明某份档案或岗位是否存在。

这是独立的 Java 21 薄库，不是已上线的服务。没有启动类、HTTP 入口、监听端口、Web starter、Servlet 容器、生产身份源或数据库适配器。Resource Server 的传递依赖包含 Spring Web 和 Spring Security Web；薄 JAR 不嵌入这些库。桌面端没有切到本模块，原登录、权限、数据库及推荐路径不变。

## 运行和复核

使用完整 JDK 21（含 `lib/ct.sym`）、Maven 3.9.9 和 Python 3。在有可信来源、已预取并核验所需依赖和插件的隔离 Maven 缓存上，从仓库根运行：

```sh
mvn -o -C -B -ntp -f server-preview/pom.xml -DfailIfNoTests=true clean verify
python3 server-preview/verify_boundary.py
```

离线缓存不全时应先补齐，不要跳过编译、测试或改成仅设置 source/target。独立 POM 使用 Spring Boot parent 4.2.0 管理 Spring Security 7.2.0 和 JUnit Jupiter 6.1.3，显式指定 Nimbus JOSE JWT 10.9.1。BOM 和 Maven 严格校验选项不等同于传递依赖锁定、签名认证或许可证审核。

- 保留原版 35 项认证约束、59 项授权与原推荐核心联测；另有 10 项合成发行方受信启动配置测试。错误、失败、跳过均须为 0。这不是桌面端回归数，也不能代替真实登录或数据库测试。
- 生成测试源时，仅复制 POM 逐项列出的 9 个主源和 2 个合成测试源。脚本核对路径、逐字节内容、测试类、报告分母，以及主输出和薄 JAR 的精确白名单（25 个身份包类和 3 个元数据文件）。它不负责检查生产部署或桌面制品。
- 合成签名材料只在测试进程内生成。不要使用真实密钥或令牌。不要上传本地报告、调试输出或构建目录。

## 哪些证据决定是否放行

1. 入口只收短期访问令牌和 2–3 个不同的正整数岗位 ID。固定合成身份域、单一受信 RSA 公钥及 key ID、RS256、at+jwt、单一 audience、client 以及本人对比 scope。经 Spring Security 的 ProviderManager、JwtAuthenticationProvider、NimbusJwtDecoder 验签。身份只来自认证成功的 JwtAuthenticationToken，不接收桌面会话或外部填入的 Authentication。
2. 验签后、Spring 默认转换前核原始字段，防止缺失的签发时间被补齐或标识转换掩盖错误。Nimbus 自身可能更早把数字主体转成字符串。因而还对**同一已认证令牌**的两个原始 JSON 对象做只否决检查，不重新建立身份。合成格式仅接受 Nimbus 可逐字节往返的紧凑对象和整数秒，拒绝重名字段、额外空白及不同转义；这是本测试域的严格约定，不是所有身份提供方的通用协议。服务器时间满足 `iat ≤ now < exp`、可选 `nbf ≤ now`，最长 5 分钟。
3. 按签发方和访问令牌主体精确匹配唯一有效学生。令牌标识、客户端、签发时间、组织、用户、档案、成员与授权世代、同意和政策修订必须符合独立、既存的本人交互授权登记。档案归属按用户外键而非档案主键核对。调用方和令牌附加的角色、组织及档案字段不授予权限。
4. 先查授权元数据，再从同一不可变观察读取已授权本人的自评。原始匹配许可不包含派生展示权。所有合法候选都要有单独聚合许可，选中项另需展示许可，精确绑定组织、岗位批准版本、内容与需求摘要。缺失时整批拒绝，不能删掉候选重算。只在测试中同包连接 [原有快照口径](../docs/match-scope.md) 和 SelectedMatchPreview；按完整集合算稀有度，仅返回选中行。
5. 在计算前和输出前独立读取。两次都检查完整性、时间、权限、候选、凭据和自评，变化整批弃用；读取自评前后及最终返回前再核时效。合成学生 7、组织 2、档案 71 选 102、101，完整集合 AB、ABD、ABDE 对应区间端点 67.1、65.0、65.4。无技能岗位 E 计入总量但自身无区间。D 的需求不符原审批时两次稳定排除 D；若计算间才变化则无结果。上述数值不是推荐效果或录用概率。

## 可选：隔离 MySQL 联测

只验证合成身份、本人自评、**预先固定**的 AB / ABD / ABDE 岗位收据。完整批次与独立批准元组必须相符；不使用真实岗位、生产 DAO 或 `MatchScopeSql`。上述默认 104 项不启动数据库，也不计入以下 35 项。不要在已有实例、应用库或包含真实数据的环境运行。

1. 独立验收方新建一次性 MySQL 8.4 实例，仅监听 `127.0.0.1` 随机高端口，关闭名称解析，使用临时 CA 和含该 IP 的服务证书。核实进程、启动时间、数据目录、端口、UUID 和事务事件采集。新建空库 `m1d_case`（utf8mb4_0900_bin），创建本机限定、口令独立、强制 TLS 的 `m1d_reader`、`m1d_writer`、`m1d_observer`。管理员仅在该空库载入一次 [合成表及列授权](src/test/resources/joint-snapshot.sql)。测试没有删表或重置逻辑。
2. 观察账号仅能读取验收方的 `m1d_watch.reader_transactions` 安全定义者视图：限定 `performance_schema.threads` 中 `PROCESSLIST_USER='m1d_reader'` 的前台连接，按 THREAD_ID 左联 events_transactions_current，返回 PROCESSLIST_ID、THREAD_ID、EVENT_ID、STATE、ACCESS_MODE、ISOLATION_LEVEL、AUTOCOMMIT。读、写、观察账号都不直授观察底表。无正向事务证据不能算通过。
3. 环境变量 `M1D_FIXTURE` 仅指向本机绝对路径的临时 Java properties 文件（权限 0600），含 `port`、`uuid`、`trust`（独立 PKCS12 信任库绝对路径）、`trustPass`、`reader`、`writer`、`observer`（后四项为口令）。不在命令行、报告或仓库留密钥。单独的干净副本中，`CONNECTOR_JAR` 指向已独立校验的官方 Connector/J 9.1.0；缺少夹具、驱动或权限必须失败，不得跳过：

```sh
mvn -o -C -B -ntp -f server-preview/pom.xml -DfailIfNoTests=true -Dtest=JdbcJointSnapshotIT \
  -Dmaven.test.additionalClasspath="$CONNECTOR_JAR" clean test
```

先独立核签发登记，再以两条新只读连接分帧读取。每帧首条 InnoDB 一致读取得批次世代与 UTC；授权及延迟自评必须是同一事务事件。显式回滚并断开后才计算或返回。数据库世代按写入协议推进，不能代替新读取序号。覆盖拒绝先于自评、同量换岗、并发改分、撤回和恢复、上游到期、查询故障与回调生命周期。回滚前、回滚后、关闭后报错是测试注入；回滚前报错只核实断开，不声称观察到显式回滚。验收后销毁隔离实例、临时身份与密钥。

## 隔离发行方验证配置

原版配置不变。另有仅包内装配方能设定的实验配置，以明确的回环 HTTPS 端口确定完整 issuer，不允许调用方选择发行方或密钥。仅该配置要求原始 scope 同时且仅有 `openid`、`skillmatch:self:compare`，以单个空格分隔。构造器仍使用已受信的公开 RSA 密钥；默认构建及运行不执行网络发现，也不接受生产身份。

另有 [实际协议同链验收](protocol-proof/README.md)：用本机 HTTPS 的合成授权服务器完成授权码与 S256 交换，再将访问令牌交给实际两份薄 JAR。单独运行，不改变默认构建或桌面登录。

## 尚未验证

ScopeReader 是可信服务端端口，当前仅有内存和隔离数据库两种合成测试实现。真实适配器必须保证签发登记不可重绑、撤销与恢复推进世代、授权和数据同一一致性视图、两次读取独立且未分页，并在授权前不取自评。时间戳与序号本身不能证明这些保证。两次观察也不能消除末次读取后的竞态，或识别未留修订痕迹的撤销再恢复。

接入真实用户之前仍需独立核准身份域、令牌契约、注册和撤权、密钥轮换、组织隔离、数据许可、事务一致性、审计与依赖治理，并分别验证桌面与服务端。测试桥不是共享生产模块，本轮不开放试点或公网访问。

# G0：核对本次发布测试有没有真正跑全

这是可选的本地检查，不是新的上线命令。原来的 [check-release.sh](../scripts/check-release.sh) 不变。
**任一平台单独通过都只记 `partial`**。本工具不创建工作流、不发布制品，也不负责证明测试宿主或报告可信。

## 先验证检查器

在仓库根目录使用 Python 3.10+。下列测试使用合成 XML 与临时工具桩，不需要数据库和真实密钥。
Linux 会走真实的发布脚本控制流，验证失败透传、缺报告拦截和后续打包检查；其他系统不运行 Linux 专项。

```bash
python3 -B -m unittest discover -s scripts/ci -p 'test_*.py' -v
```

## Linux：完整发布命令 + 强制核对

1. 从审核过的提交建立**全新、干净、无 `.env`** 的独立副本，记录 `git rev-parse HEAD`。不要在日常开发库或真实用户环境运行。要求 Bash、Git、Python 3.10+、JDK 21（设置 `JAVA_HOME`）、预装 Maven 3.9.9、Xvfb、xauth、xdpyinfo 及 JavaFX 所需的 GTK 等原生库。用专用空白账号环境；预先准备可信的 Maven 离线缓存，缺依赖直接失败，不临时联网下载。
2. 由测试负责人单独提供**可销毁、仅限回环的 MySQL 8.4 实例**，确认 127.0.0.1:3307 归属、启用 TLS 并预置专用应用账号 `skillmatch_ci`。通过测试环境注入两个独立随机口令 `SKILLMATCH_DB_PASSWORD` 和 `SKILLMATCH_DB_ROOT_PASSWORD`，不在命令、仓库或日志中填写。夹具使用 root 建库、授权、清理测试行并创建或删除临时库和账号。以下确认变量是操作者对隔离性的声明，不是实例所有权探测。无法确认，停止。
3. 仅在该独立环境执行：

```bash
export SM_CI_DISPOSABLE_DB=1 SKILLMATCH_DB_MODE=demo SKILLMATCH_DB_USER=skillmatch_ci
export SKILLMATCH_TEST_DB=skillmatch_test_ci SKILLMATCH_FX_TEST=1
export SKILLMATCH_NAV_DB_TEST=127.0.0.1:3307/skillmatch_test_nav
export SKILLMATCH_DB_URL="jdbc:mysql://${SKILLMATCH_NAV_DB_TEST}?sslMode=REQUIRED&characterEncoding=UTF-8"
export SKILLMATCH_INTAKE_ENABLED=false SKILLMATCH_LLM_ENABLED=false
unset SKILLMATCH_LLM_API_KEY
SM_MVN="$PWD/scripts/ci/verify-maven.sh" xvfb-run -a bash scripts/check-release.sh
```

不要直接运行适配器。原脚本在独立临时目录启动它。适配器先以 `BusinessTimeIntegrationTest` 初始化导航库，
再创建时间标记，用 `mvn -o -DfailIfNoTests=true -B -ntp clean verify` 清除上轮输出并运行主套件。
任何一次 Maven 非零都保留原退出码，不再解析历史报告。成功后在原脚本清理前读取本轮 XML；
随后原脚本仍须完成 shaded JAR、必需资源、配置排除和评估产物检查。**以最外层命令的退出码为准**，
不能只看中间的 `reports_verified`，失败后不能分发残留旧制品。

数据库测试夹具要求加密连接，共用夹具还校验该会话的 TLS 密码套件；上述本地 URL 的 `sslMode=REQUIRED` 不验证服务器身份。部分权限测试仍依赖本机账号来源，容器 NAT 的客户端地址不一定等同于回环。
不要关闭服务器安全要求或扩大授权来换绿灯。数据库或 Docker 网络不兼容时保留失败，另案修复。
`-o` 只约束 Maven 依赖下载，不能替代宿主网络隔离。不要向环境注入业务凭据或外部服务密钥。

## Windows：补测两项 DPAPI

在真实 Windows 的同一提交、新的无配置副本内运行，使用预装的 JDK 21、Maven 3.9.9 和 Python 3.10+。
该测试只使用临时合成密钥，不要指向已安装的应用目录。不要启用 Maven/Java 参数覆盖。
以下 PowerShell 命令不连接 MySQL，不代表 Windows 全量发布测试。

```powershell
$sha = git rev-parse --verify HEAD
if ($LASTEXITCODE -ne 0 -or (git status --porcelain) -or (Test-Path .env)) { throw 'WORKSPACE' }
$marker = New-TemporaryFile
try {
  mvn.cmd -o -B -ntp '-DfailIfNoTests=true' '-Dtest=WindowsDpapiVaultTest' clean test *> $null
  if ($LASTEXITCODE -ne 0) { throw 'MAVEN_TEST' }
  python -I scripts/ci/check_reports.py windows-dpapi $marker.FullName $sha
  if ($LASTEXITCODE -ne 0) { throw 'REPORT_CHECK' }
} finally {
  Remove-Item -LiteralPath $marker.FullName
}
```

## 托管 CI 配方（未启用）

[企业分支 CI 示例](ci/enterprise-checks.yml.example) 不在 `.github/workflows/`，不会触发任何任务，也不能作为分支保护的通过证据。本地复现使用上面的命令，不需要启用工作流。

经仓库维护者审核并确认有工作流写入权限后，才在 `feat/enterprise-foundation` 上单独评审启用；不要写入 `main`。配方仅匹配指定公开仓库和分支的 push，使用 GitHub 托管 runner、只读仓库权限，不部署、不上传原始报告、不需要业务密钥，也不使用自托管 runner。

- Ubuntu 检查报告契约、启动器和 SQL 镜像，不启动 MySQL、不运行 JavaFX。Windows 从 Maven Central 下载固定 Maven ZIP，核对 SHA-256 后才解压；用独立缓存预热，再离线执行两个原生 DPAPI 测试。仓库的 Maven Wrapper 不变。
- 检查 Actions 运行对应的提交是否等于待验收 SHA，以及 **同一运行及重跑序号下两个任务的最终检查步骤均实际执行成功、没有跳过**。Ubuntu 需出现 `report_contract_passed` 不少于 16 项与 `release_gate=partial`，Windows 需有同一提交的 `reports_verified`，两项原生测试通过、零跳过。只看绿色状态不能证明工作跑过；失败请在隔离的本地环境按同一提交排查。
- 即使这两个托管任务全部成功，也只是部分验收。仍需另跑上面的 Linux 全量发布命令，不能替代完整 G0、回滚演练或生产放行。

## 复核规则

- `linux-full` 按当前副本的 `src/test/java/**/*Test.java` 建立清单，逐项核对普通测试方法和已登记的参数化索引。基点 `5bbc1f4` 为 98 套、667 项，仅作下限；增加普通测试会扩展必需清单，不会沿用旧分母。采用单文件单类、`@Test void` 的现有约定；新增参数源、嵌套类、工厂、注入参数或命名规范时先更新检查器并补回归，不把它当通用 Java 解析器。
- 关键套件最低项数：目录 MySQL / 容量 / HTTP 为 8 / 3 / 4，推荐契约 3，导入审核 3，结构初始化 6，数据库监控 4，业务时间 2，布局与导航各 1。只允许 `WindowsDpapiVaultTest` 指定的两项因 Linux 被跳过。Windows 只接受同两项实际执行且零跳过。
- 检查文件集合、时间标记（4 小时内、同一时钟）、XML 声明、OS、Java 版本、类名、方法身份、逐项结果和汇总数。缺项、额外 XML、重复、未知跳过、失败后重跑、损坏、旧文件、符号链接或单文件超过 4 MiB 均拒绝。当前 Surefire 通常无 XML 时间戳，依赖全新工作区、`clean` 和文件修改时间；这不能防范伪造报告。
- 仅保留脱敏摘要：提交号、平台、计数、清单摘要，或固定错误码。两平台清单范围不同，摘要不应互相比对。只在受控环境本地排查；不上传环境、原始 XML、堆栈、日志或密钥。核同一提交、最外层退出码、产物及独立复核记录后再填写[发布检查单](release-readiness.md)。任何一项缺证都不算 G0 放行。

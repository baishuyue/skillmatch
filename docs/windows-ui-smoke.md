# Windows x64 界面自检 · SkillMatch

这是一份**离线界面自检包**，不是安装程序，也不会自动安装 Java。准备 **Windows 10/11 x64 和 64 位 Java 21**；不需要 Maven、Git Bash、MySQL、账号或网络。不要在里面输入个人信息。

1. 将压缩包**全部解压**到可写目录。双击 `Check-UI.cmd`，不要单独双击 lib 里的 jar。
2. 让窗口自动走完启动页、登录、空用户名提示、注册、滚动至提交按钮的流程。注册页使用空专业列表，输入已禁用。关闭太早会判定失败。
3. 成功时控制台最后显示 `PASS`。查看旁边新生成的 `ui-check-…` 目录：`report.txt` 包含系统、Java 版本、实际逻辑窗口和缩放；五张 PNG 仅来自应用自身空表单，**不会截取桌面或其他程序**。不会自动上传。
4. 若没有报告，先在命令提示符运行 `java -version`。优先读取 `JAVA_HOME\bin\java.exe`，其次使用 PATH。如果 Java 版本或架构不符，先改用 64 位 Java 21，再运行。不要关闭安全防护或改数据库配置。

原生验收应在 100%、125%、150% 系统缩放下分别开启自检，确认插画、中文内容、表单提示和按钮没有遮挡。在带空格和中文的本地路径也测一次。自检只验证实际 JavaFX 渲染、真实登录/注册控制器的空值校验和按钮可见性；不登录、不建表、不连数据库、不调用 AI，更不替代登录后三角色或全栈验收。通过后仍须按仓库 `docs/release-readiness.md` 在独立测试实例做完整回归。

## 工程复现

- 交叉构建：在仓库根使用 Bash、Git、Python 3、JDK 21 和 Maven Wrapper，执行 `bash scripts/windows/build-ui-smoke.sh`。可用 `SM_MVN` 指向现有 Maven 3.9+ 绝对路径。脚本归档当前 **HEAD**，不带未提交更改；输出到仓库同级带版本号的 ZIP，不覆盖已有文件。包中 `REVISION.txt` 记录源码版本，`SHA256SUMS` 记录文件校验值。未含 Java 运行时。
- 自检入口与业务启动入口分开。Win64 交叉包检查 JavaFX DLL 的 PE 机器码、必需资源和归档 CRC；为避免误连库，打包不运行集成测试。Linux/Monocle 复现需另用 Linux JavaFX jar，结果**不算** Windows 原生验收。Windows 自动运行前可在当前命令提示符设置 `set SM_UI_NONINTERACTIVE=1` 取消结束暂停，检查退出码为 0 且有本次 PASS 报告。
- 控制器的公开双参数构造仍供正式 FXML 读取专业字典。仅自检 jar 使用包内依赖注入，线上没有演示旁路开关。包仅供项目内部验证，不是公开分发版。

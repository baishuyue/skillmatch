@echo off
rem ============================================================
rem SkillMatch 启动脚本(Windows;技术设计 12.5):
rem   1) 把 .env 读取到当前进程环境(口令不出现在命令行);
rem   2) JAVA_HOME 指向项目外便携 JDK(..\tools\jdk-21);
rem   3) Maven:优先项目外便携版(..\tools\maven,3.9.9),没有时回退 Maven Wrapper(mvnw.cmd);
rem      本地仓库用用户默认 ~/.m2(已预热;Maven Wrapper 备用口径,HANDOFF v1.5);
rem   4) 数据库须已启动(本脚本不检测、不启动 MySQL):先在 Git Bash 执行 scripts/setup-db.sh init/start。
rem ============================================================
setlocal
cd /d "%~dp0"
set "TOOLS=%~dp0..\tools"

if not exist ".env" (
  echo 缺少 .env:先执行 copy .env.example .env 并填写口令
  exit /b 1
)
for /f "usebackq eol=# delims== tokens=1,*" %%K in (".env") do set "%%K=%%V"

if not exist "%TOOLS%\jdk-21\bin\java.exe" (
  echo 未找到便携 JDK:%TOOLS%\jdk-21
  echo 下载 JDK 21^(Adoptium^) 解压到 tools\jdk-21,步骤见 README
  exit /b 1
)
set "JAVA_HOME=%TOOLS%\jdk-21"

set "MVN=%TOOLS%\maven\bin\mvn.cmd"
if not exist "%MVN%" (
  if exist "mvnw.cmd" set "MVN=mvnw.cmd"
)
if not exist "%MVN%" (
  echo 未找到 Maven:缺少 %TOOLS%\maven 与 mvnw.cmd,请按 README 准备
  exit /b 1
)

echo JAVA_HOME=%JAVA_HOME%
call "%MVN%" javafx:run
endlocal
@echo off
rem ============================================================
rem SkillMatch 启动脚本(Windows;技术设计 12.5):
rem   1) 把 .env 读取到当前进程环境(口令不出现在命令行);
rem   2) JAVA_HOME 指向项目外便携 JDK(..\tools\jdk-21);
rem   3) MAVEN_USER_HOME 指向项目内 .m2(12.3 Maven 隔离);
rem   4) 优先 Maven Wrapper(mvnw.cmd);没有时回退 ..\tools\maven。
rem 先启动数据库(二选一):scripts\setup-db.bat init 或 docker compose up -d mysql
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
set "MAVEN_USER_HOME=%~dp0.m2"

set "MVN=%TOOLS%\maven\bin\mvn.cmd"
if exist "mvnw.cmd" set "MVN=mvnw.cmd"
if not exist "%MVN%" (
  echo 未找到 Maven:缺少 mvnw.cmd 与 %TOOLS%\maven,请按 README 准备
  exit /b 1
)

echo JAVA_HOME=%JAVA_HOME%
call "%MVN%" -Dmaven.repo.local=.m2\repository javafx:run
endlocal
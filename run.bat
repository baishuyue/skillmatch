@echo off
rem ============================================================
rem SkillMatch 启动脚本(Windows;技术设计 12.5):
rem   1) 把 .env 读取到当前进程环境(口令不出现在命令行);
rem   2) JDK 21 查找回退链(D-03,对齐 run.sh):tools\jdk-21 → 环境变量 JAVA_HOME → 系统 PATH 的 java;
rem   3) Maven 查找回退链:优先项目外便携版(..\tools\maven,3.9.9),没有时回退 Maven Wrapper(mvnw.cmd);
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

rem ---- JDK 21 回退链(D-03,对齐 run.sh):tools\jdk-21 → 环境变量 JAVA_HOME → PATH 的 java ----
if exist "%TOOLS%\jdk-21\bin\java.exe" goto jdk_tools
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" goto jdk_home
where java >nul 2>&1
if not errorlevel 1 goto jdk_path
echo 未找到 JDK 21:依次尝试以下位置均失败
echo   1^) %TOOLS%\jdk-21
echo   2^) 环境变量 JAVA_HOME 指向的 JDK
echo   3^) 系统 PATH 里的 java
echo 请安装 JDK 21^(Adoptium^) 或解压便携版到 tools\jdk-21,步骤见 README
exit /b 1

:jdk_tools
set "JAVA_HOME=%TOOLS%\jdk-21"
goto jdk_done

:jdk_home
echo 回退到环境变量 JAVA_HOME 的 JDK:%JAVA_HOME%
goto jdk_done

:jdk_path
set "JAVA_EXE="
for /f "usebackq delims=" %%J in (`where java`) do (
  if not defined JAVA_EXE set "JAVA_EXE=%%J"
)
for %%A in ("%JAVA_EXE%") do set "JAVA_BIN_DIR=%%~dpA"
for %%B in ("%JAVA_BIN_DIR%..") do set "JAVA_HOME=%%~fB"
if exist "%JAVA_HOME%\bin\java.exe" goto jdk_path_ok
set "JAVA_HOME="
echo 警告:PATH 里的 java 不在标准 JDK 目录,无法反推 JAVA_HOME,已清空交由 Maven 自行解析
goto jdk_done

:jdk_path_ok
echo 回退到系统 PATH 的 java:JAVA_HOME=%JAVA_HOME%
goto jdk_done

:jdk_done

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
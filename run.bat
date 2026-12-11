@echo off
chcp 65001 >nul
rem ============================================================
rem SkillMatch 启动脚本(Windows;技术设计 12.5):
rem   1) 切换控制台代码页为 UTF-8(F-05;本文件 UTF-8 无 BOM);
rem   2) 把 .env 读取到当前进程环境(口令不出现在命令行);
rem   3) JDK 21 查找回退链(D-03)+ 主版本校验(F-04/F-05):
rem      tools\jdk-21 → 环境变量 JAVA_HOME → 系统 PATH 的 java;
rem      每个候选都实际执行 -version 解析主版本,主版本不是 21
rem      (含 Oracle javapath 指向旧版)的候选跳过、继续回退,
rem      全部不满足时给清晰中文提示并以退出码 1 结束;
rem   4) Maven 查找回退链:优先项目外便携版(..\tools\maven,3.9.9),没有时回退 Maven Wrapper(mvnw.cmd);
rem      本地仓库用用户默认 ~/.m2(已预热;Maven Wrapper 备用口径,HANDOFF v1.5);
rem   5) 数据库须已启动(本脚本不检测、不启动 MySQL):先在 Git Bash 执行 scripts/setup-db.sh init/start。
rem ============================================================
setlocal
cd /d "%~dp0"
set "TOOLS=%~dp0..\tools"

if not exist ".env" (
  echo 缺少 .env:先执行 copy .env.example .env 并填写口令
  exit /b 1
)
for /f "usebackq eol=# delims== tokens=1,*" %%K in (".env") do set "%%K=%%V"

rem ---- JDK 21 回退链 + 主版本校验(D-03 + F-04/F-05):tools\jdk-21 → JAVA_HOME → PATH 的 java ----
if exist "%TOOLS%\jdk-21\bin\java.exe" goto jdk_tools
goto jdk_home_check

:jdk_tools
call :check_java_21 "%TOOLS%\jdk-21\bin\java.exe"
if not errorlevel 1 goto jdk_tools_ok
echo 候选 1^) %TOOLS%\jdk-21 存在但主版本不是 21,继续按回退链尝试
goto jdk_home_check

:jdk_tools_ok
set "JAVA_HOME=%TOOLS%\jdk-21"
goto jdk_done

:jdk_home_check
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" goto jdk_home
goto jdk_path_check

:jdk_home
call :check_java_21 "%JAVA_HOME%\bin\java.exe"
if not errorlevel 1 goto jdk_home_ok
echo 候选 2^) 环境变量 JAVA_HOME 指向的不是 JDK 21,继续按回退链尝试
goto jdk_path_check

:jdk_home_ok
echo 回退到环境变量 JAVA_HOME 的 JDK:%JAVA_HOME%
goto jdk_done

:jdk_path_check
where java >nul 2>&1
if not errorlevel 1 goto jdk_path
goto jdk_none

:jdk_path
set "JAVA_EXE="
for /f "usebackq delims=" %%J in (`where java`) do (
  if not defined JAVA_EXE set "JAVA_EXE=%%J"
)
call :check_java_21 "%JAVA_EXE%"
if not errorlevel 1 goto jdk_path_ok
echo 候选 3^) 系统 PATH 里的 java 不是 JDK 21(常见于 Oracle javapath 指向旧版),不再静默使用
goto jdk_none

:jdk_path_ok
for %%A in ("%JAVA_EXE%") do set "JAVA_BIN_DIR=%%~dpA"
for %%B in ("%JAVA_BIN_DIR%..") do set "JAVA_HOME=%%~fB"
if exist "%JAVA_HOME%\bin\java.exe" goto jdk_path_set
set "JAVA_HOME="
echo 警告:PATH 里的 java 不在标准 JDK 目录,无法反推 JAVA_HOME,已清空交由 Maven 自行解析
goto jdk_done

:jdk_path_set
echo 回退到系统 PATH 的 java:JAVA_HOME=%JAVA_HOME%
goto jdk_done

:jdk_none
echo 未找到 JDK 21:依次尝试以下位置均失败或主版本不是 21
echo   1^) %TOOLS%\jdk-21
echo   2^) 环境变量 JAVA_HOME 指向的 JDK
echo   3^) 系统 PATH 里的 java
echo 请安装 JDK 21^(Adoptium^) 并设置环境变量 JAVA_HOME 指向其安装目录,
echo 或解压便携版到 tools\jdk-21,步骤见 README
exit /b 1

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
goto :eof

rem ---- 子程序:校验 %1 的 java 主版本为 21(通过 → errorlevel 0)----
rem 版本号取 -version 输出第一行的第 3 个空格分隔字串(双引号里的版本串,
rem 如 "21.0.5"/"17.0.9";%%~A 去包裹引号,该位置与输出语言无关);
rem usebackq 令引号串按文件路径解析(%TEMP% 可能含空格);
rem 执行失败/无法解析 → SM_JAVA_VER 为空 → 视为不是 JDK 21。
:check_java_21
set "SM_JAVA_VER="
call "%~1" -version > "%TEMP%\skillmatch-java-version.txt" 2>&1
for /f "usebackq tokens=3" %%A in ("%TEMP%\skillmatch-java-version.txt") do (
  if not defined SM_JAVA_VER set "SM_JAVA_VER=%%A"
)
del "%TEMP%\skillmatch-java-version.txt" >nul 2>&1
if "%SM_JAVA_VER%"=="21" exit /b 0
if "%SM_JAVA_VER:~0,3%"=="21." exit /b 0
exit /b 1
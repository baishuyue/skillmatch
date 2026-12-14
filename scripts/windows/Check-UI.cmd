@echo off
setlocal DisableDelayedExpansion
chcp 65001 >nul
pushd "%~dp0" || exit /b 2
set "JVM=java.exe"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JVM=%JAVA_HOME%\bin\java.exe"
echo SkillMatch - Windows x64 UI check - no login, database or network required.
echo Please leave the window open until the automated checks finish.
"%JVM%" -Dfile.encoding=UTF-8 -cp "lib\check.jar;lib\skillmatch.jar" com.dgut.skillmatch.ui.UiSmoke
set "RC=%ERRORLEVEL%"
if not "%RC%"=="0" echo Check failed. Verify Java 21 x64, JAVA_HOME and the extracted lib directory. See README.md.
popd
if not defined SM_UI_NONINTERACTIVE pause
endlocal & exit /b %RC%

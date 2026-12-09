@echo off
setlocal

REM Always run from the project root directory (safe even when double-clicked or run as Admin)
pushd "%~dp0" || (
    echo [ERROR] Could not switch to project directory: "%~dp0"
    exit /b 1
)

set "MODE=%~1"
set "INTERACTIVE=0"
if "%MODE%"=="" set "INTERACTIVE=1"

if /i "%MODE%"=="help" goto show_help
if /i "%MODE%"=="--help" goto show_help
if /i "%MODE%"=="-h" goto show_help
if "%MODE%"=="/?" goto show_help

REM Collect any extra CLI flags passed after the mode argument (e.g. --port 9000 or --cli ...)
set "EXTRA_ARGS="
if not "%MODE%"=="" goto collect_args
goto after_args

:collect_args
shift
if "%~1"=="" goto after_args
set "EXTRA_ARGS=%EXTRA_ARGS% "%~1""
goto collect_args

:after_args
REM Validate known CLI mode early before compiling
if not "%MODE%"=="" (
    if /i not "%MODE%"=="client" (
        if /i not "%MODE%"=="server" (
            if /i not "%MODE%"=="local" (
                if /i not "%MODE%"=="build" (
                    echo [ERROR] Unknown mode: "%MODE%"
                    echo.
                    goto show_help_err
                )
            )
        )
    )
)

REM Verify project source files are present alongside run.bat
if not exist "src\com\teamchat\client\ClientUI.java" (
    echo [ERROR] Project source files were not found under "%CD%\src".
    echo         Keep run.bat inside the TeamChat project folder.
    goto exit_error
)

echo [1/3] Checking for Java JDK 17 or newer...
call :find_jdk
if not defined JAVAC_EXE goto handle_missing_jdk

:jdk_ready
for /f "delims=" %%V in ('"%JAVAC_EXE%" -version 2^>^&1') do set "JDK_VER=%%V"
echo       Found %JDK_VER% ^("%JAVA_EXE%"^)

echo [2/3] Compiling TeamChat...
if not exist "out" mkdir "out"
if not exist "downloads" mkdir "downloads"

"%JAVAC_EXE%" --release 17 -encoding UTF-8 -d out ^
    src\com\teamchat\common\*.java ^
    src\com\teamchat\server\*.java ^
    src\com\teamchat\client\*.java
if errorlevel 1 (
    echo [ERROR] Compilation failed. See compiler errors above.
    goto exit_error
)
echo       Compilation succeeded.

if /i "%MODE%"=="build" (
    echo [3/3] Build complete.
    goto exit_ok
)
if /i "%MODE%"=="client" goto run_client
if /i "%MODE%"=="server" goto run_server
if /i "%MODE%"=="local" goto run_local

:menu
echo.
echo ============================================================
echo   TeamChat - Java Instant Messenger
echo ============================================================
echo   [1] Launch Client GUI ^(connect to a server^)      [Default]
echo   [2] Start Local Server + Client GUI ^(this PC^)
echo   [3] Start Server Only ^(host on port 8080^)
echo   [Q] Quit
echo ------------------------------------------------------------
set "CHOICE=1"
set /p "CHOICE=Select option [1-3, Enter=1]: "
set "CHOICE=%CHOICE:"=%"

if "%CHOICE%"=="1" goto run_client
if "%CHOICE%"=="2" goto run_local
if "%CHOICE%"=="3" goto run_server
if /i "%CHOICE%"=="Q" goto exit_ok

echo Invalid selection: "%CHOICE%". Please enter 1, 2, 3, or Q.
goto menu

:run_client
echo.
echo [3/3] Launching TeamChat Client...
echo       Demo accounts: alice, bob, charlie, dave, eve ^(password: 123^)
"%JAVA_EXE%" -cp out com.teamchat.client.ClientUI%EXTRA_ARGS%
if errorlevel 1 goto exit_error
goto exit_ok

:run_local
if not exist "users.properties" (
    echo [ERROR] Missing users.properties in "%CD%".
    goto exit_error
)
echo.
echo [3/3] Starting local TeamChat Server ^(port 8080^) and Client GUI...
echo       Demo accounts: alice, bob, charlie, dave, eve ^(password: 123^)
echo       Tip: Run run.bat again and choose [1] to open a second chat window.
call :print_lan_ips
start "TeamChat Server (Port 8080)" "%JAVA_EXE%" -cp out com.teamchat.server.ChatServer --port 8080
ping 127.0.0.1 -n 2 >nul
"%JAVA_EXE%" -cp out com.teamchat.client.ClientUI%EXTRA_ARGS%
if errorlevel 1 goto exit_error
goto exit_ok

:run_server
if not exist "users.properties" (
    echo [ERROR] Missing users.properties in "%CD%".
    goto exit_error
)
echo.
echo [3/3] Starting TeamChat Server ^(Press Ctrl+C to stop^)...
call :print_lan_ips
"%JAVA_EXE%" -cp out com.teamchat.server.ChatServer%EXTRA_ARGS%
if errorlevel 1 goto exit_error
goto exit_ok

:handle_missing_jdk
echo.
echo [ERROR] Java JDK 17 or newer was not found on this computer.
echo         TeamChat needs a Java 17+ JDK ^(both javac and java^) to compile and run.
if "%INTERACTIVE%"=="1" (
    where winget >nul 2>&1
    if not errorlevel 1 (
        echo.
        set "INSTALL_JDK=N"
        set /p "INSTALL_JDK=Install Eclipse Temurin JDK 21 LTS automatically via winget now? [Y/N]: "
        set "INSTALL_JDK=%INSTALL_JDK:"=%"
        if /i "%INSTALL_JDK%"=="Y" goto install_with_winget
    )
)
echo.
echo Please install Java JDK 17 or 21 LTS from:
echo   https://adoptium.net/temurin/releases/?version=21
echo ^(Or run: winget install --id EclipseAdoptium.Temurin.21.JDK -e^)
echo Then run this script again.
goto exit_error

:install_with_winget
echo.
echo Installing Eclipse Temurin JDK 21 LTS via winget...
winget install --id EclipseAdoptium.Temurin.21.JDK -e --source winget
call :find_jdk
if defined JAVAC_EXE (
    echo.
    echo JDK installed successfully! Continuing setup...
    goto jdk_ready
)
echo.
echo [WARN] JDK installation finished or was canceled, but javac 17+ was not detected yet.
echo        Close this window and double-click run.bat again, or download JDK 21 from:
echo        https://adoptium.net/temurin/releases/?version=21
goto exit_error

:find_jdk
set "JAVAC_EXE="
set "JAVA_EXE="

REM 1. Check JAVA_HOME if set
if defined JAVA_HOME (
    for /f "delims=" %%H in ("%JAVA_HOME%") do call :try_javac "%%~H\bin\javac.exe"
)
if defined JAVAC_EXE exit /b 0

REM 2. Check all javac.exe entries on PATH
for /f "delims=" %%I in ('where javac 2^>nul') do (
    if not defined JAVAC_EXE call :try_javac "%%~fI"
)
if defined JAVAC_EXE exit /b 0

REM 3. Check standard Windows JDK installation locations
call :scan_jdk_dir "%ProgramFiles%\Eclipse Adoptium"
if defined JAVAC_EXE exit /b 0
call :scan_jdk_dir "%ProgramFiles%\Java"
if defined JAVAC_EXE exit /b 0
call :scan_jdk_dir "%ProgramFiles%\Microsoft"
if defined JAVAC_EXE exit /b 0
call :scan_jdk_dir "%ProgramFiles%\Amazon Corretto"
if defined JAVAC_EXE exit /b 0
call :scan_jdk_dir "%ProgramFiles%\BellSoft"
if defined JAVAC_EXE exit /b 0
call :scan_jdk_dir "%LOCALAPPDATA%\Programs\Eclipse Adoptium"
if defined JAVAC_EXE exit /b 0
exit /b 1

:scan_jdk_dir
if "%~1"=="" exit /b 0
if not exist "%~1" exit /b 0
for /f "delims=" %%D in ('dir /b /ad /o-n "%~1\*jdk*" 2^>nul') do (
    if not defined JAVAC_EXE call :try_javac "%~1\%%D\bin\javac.exe"
)
exit /b 0

:try_javac
if "%~1"=="" exit /b 1
if not exist "%~f1" exit /b 1
if not exist "%~dp1java.exe" exit /b 1
"%~f1" --release 17 -version >nul 2>&1
if errorlevel 1 exit /b 1
"%~dp1java.exe" --version >nul 2>&1
if errorlevel 1 exit /b 1
set "JAVAC_EXE=%~f1"
set "JAVA_EXE=%~dp1java.exe"
exit /b 0

:print_lan_ips
echo       Local network IPv4 address^(es^) for friends on the same Wi-Fi/LAN:
for /f "tokens=2 delims=:" %%A in ('ipconfig ^| findstr /i "IPv4" 2^>nul') do (
    echo        -%%A
)
exit /b 0

:show_help
call :print_usage
goto exit_ok

:show_help_err
call :print_usage
goto exit_error

:print_usage
echo Usage:
echo   run.bat                  Verify JDK 17+, compile, and open launch menu
echo   run.bat client [args]    Verify JDK 17+, compile, and launch ClientUI
echo   run.bat local  [args]    Verify JDK 17+, compile, start local server + ClientUI
echo   run.bat server [args]    Verify JDK 17+, compile, and start ChatServer
echo   run.bat build            Verify JDK 17+ and compile only
echo   run.bat help             Show this help message
exit /b 0

:exit_error
if "%INTERACTIVE%"=="1" (
    echo.
    pause
)
popd
endlocal
exit /b 1

:exit_ok
popd
endlocal
exit /b 0

@REM ---------------------------------------------------------------------------
@REM Maven Wrapper bootstrap script for Windows
@REM ---------------------------------------------------------------------------
@ECHO OFF
SETLOCAL

SET "BASE_DIR=%~dp0"
SET "PROPERTIES_FILE=%BASE_DIR%.mvn\wrapper\maven-wrapper.properties"

IF NOT EXIST "%PROPERTIES_FILE%" (
  ECHO Maven Wrapper properties are missing: %PROPERTIES_FILE% 1>&2
  EXIT /B 1
)

FOR /F "usebackq tokens=1,* delims==" %%A IN ("%PROPERTIES_FILE%") DO (
  IF "%%A"=="distributionUrl" SET "DISTRIBUTION_URL=%%B"
)

IF "%DISTRIBUTION_URL%"=="" (
  ECHO distributionUrl is missing from Maven Wrapper properties. 1>&2
  EXIT /B 1
)

FOR %%I IN ("%DISTRIBUTION_URL%") DO SET "ARCHIVE_NAME=%%~nxI"
SET "MAVEN_HOME_NAME=%ARCHIVE_NAME:-bin.zip=%"
SET "DIST_ROOT=%BASE_DIR%.mvn\wrapper\dists"
SET "MAVEN_HOME=%DIST_ROOT%\%MAVEN_HOME_NAME%"
SET "MVN_CMD=%MAVEN_HOME%\bin\mvn.cmd"

IF NOT EXIST "%MVN_CMD%" (
  IF NOT EXIST "%DIST_ROOT%" MKDIR "%DIST_ROOT%"
  SET "ARCHIVE_PATH=%DIST_ROOT%\%ARCHIVE_NAME%"
  IF NOT EXIST "%ARCHIVE_PATH%" (
    powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference = 'Stop'; Invoke-WebRequest -Uri '%DISTRIBUTION_URL%' -OutFile '%ARCHIVE_PATH%'"
    IF ERRORLEVEL 1 EXIT /B %ERRORLEVEL%
  )
  powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference = 'Stop'; Expand-Archive -Path '%ARCHIVE_PATH%' -DestinationPath '%DIST_ROOT%' -Force"
  IF ERRORLEVEL 1 EXIT /B %ERRORLEVEL%
)

CALL "%MVN_CMD%" %*
EXIT /B %ERRORLEVEL%

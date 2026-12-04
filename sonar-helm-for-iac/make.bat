@echo off
setlocal

WHERE /q go
IF ERRORLEVEL 1 (
  ECHO go is not installed 1>&2
  EXIT /B 1
)

IF "%~1"=="" GOTO :usage
IF NOT "%~2"=="" GOTO :usage
IF "%~1"=="build" GOTO :compile_binaries
IF "%~1"=="test" GOTO :generate_test_report
IF "%~1"=="clean" GOTO :clean
ECHO Unrecognized command %~1 1>&2
EXIT /B 1

:usage
ECHO Usage: %~nx0 build ^| clean ^| test 1>&2
EXIT /B 1

:compile_binaries
SET GOOS=windows
SET GOARCH=amd64
SET CGO_ENABLED=0
CALL go build -buildmode=exe -o build/executable/sonar-helm-for-iac-windows-amd64 ./src
EXIT /B %ERRORLEVEL%

:generate_test_report
SET CGO_ENABLED=0
IF NOT EXIST build MKDIR build
CALL go test ./src/... -timeout 5s -json > build/test-report.json
SET "GO_TEST_EXIT=%ERRORLEVEL%"
IF "%GO_TEST_EXIT%"=="0" EXIT /B 0
ECHO Go tests failed, contents of build/test-report.json: 1>&2
TYPE build\test-report.json 1>&2
EXIT /B %GO_TEST_EXIT%

:clean
DEL "build\executable\sonar-helm-for-iac-*"
DEL "build\test-report.json"
EXIT /B 0

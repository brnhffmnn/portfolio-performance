@echo off
setlocal EnableExtensions

set "APP_HOME=%~dp0"
set "JAVA_EXE=%APP_HOME%jre\bin\java.exe"

if not exist "%JAVA_EXE%" goto :no_java

"%JAVA_EXE%" -XX:+IgnoreUnrecognizedVMOptions -Djava.awt.headless=true -Djdk.xml.elementAttributeLimit=0 -Dfile.encoding=UTF-8 %PORTFOLIO_CLI_OPTS% -cp "%APP_HOME%lib\*" name.abuchen.portfolio.cli.PortfolioCliMain %*
set "EXIT_CODE=%ERRORLEVEL%"
endlocal & exit /b %EXIT_CODE%

:no_java
echo Error: Bundled Java runtime not found at "%JAVA_EXE%" 1>&2
endlocal & exit /b 1

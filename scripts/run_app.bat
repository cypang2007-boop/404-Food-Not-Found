@echo off
rem Starts the whole app from the current code: the Java server on 8080 serves the API and the web page.
rem Run from anywhere: scripts\run_app.bat   (needs Java 17 and Maven on PATH)
rem Always run this instead of an old jar: the page checks the server's API version
rem and shows a banner if the backend is older than the page.
setlocal
netstat -ano | findstr /r /c:":8080 .*LISTENING" >nul
if %errorlevel%==0 (
  echo Port 8080 is already in use, probably by an older backend:
  netstat -ano | findstr /r /c:":8080 .*LISTENING"
  echo Stop it first, e.g.  taskkill /PID ^<last number above^> /F   then run this again.
  exit /b 1
)
start "404 backend" cmd /k "cd /d "%~dp0..\backend" && mvn -q spring-boot:run"
echo Starting on http://localhost:8080/member4.html (takes ~20 s)
timeout /t 20 /nobreak >nul
start "" http://localhost:8080/member4.html

@echo off
rem Starts the whole app from the current code: backend on 8080, web page on 5500.
rem Run from anywhere: scripts\run_app.bat   (needs Java 17, Maven and Python on PATH)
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
start "404 web" cmd /k "cd /d "%~dp0..\frontend" && python -m http.server 5500"
echo Backend starting on http://localhost:8080 (takes ~20 s), page on http://localhost:5500/member4.html
timeout /t 20 /nobreak >nul
start "" http://localhost:5500/member4.html

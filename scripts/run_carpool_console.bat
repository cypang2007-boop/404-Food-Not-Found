@echo off
rem Member 4 carpool console (independent Scanner workflow, course rule).
rem Run from the project root: scripts\run_carpool_console.bat [dataDir]
cd /d "%~dp0..\backend"
mvn -q compile exec:java -Dexec.mainClass=com.foodnotfound.console.CarpoolConsoleApp -Dexec.args="%~dp0..\data"

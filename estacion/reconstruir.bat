@echo off
set PATH=%~dp0;%PATH%
if "%~1"=="" (echo Arrastra el ZIP de escaneo sobre este archivo. & pause & exit /b)
python "%~dp0a3des_estacion.py" "%~1"
pause

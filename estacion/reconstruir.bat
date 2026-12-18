@echo off
chcp 65001 >nul
set PATH=%~dp0;%PATH%
set PYTHONUTF8=1
if "%~1"=="" goto ayuda
if "%~2"=="" goto solo
if /i "%~x1"==".zip" (python "%~dp0a3des_estacion.py" "%~1" --fotos "%~2") else (python "%~dp0a3des_estacion.py" "%~2" --fotos "%~1")
goto fin
:solo
python "%~dp0a3des_estacion.py" "%~1"
goto fin
:ayuda
echo Arrastra el ZIP del escaneo sobre este archivo.
echo Opcional: arrastra el ZIP y una carpeta de fotos (camara o dron) al mismo tiempo.
:fin
pause

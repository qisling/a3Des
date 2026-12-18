@echo off
echo Instalando dependencias de la estacion a3Des...
python -m pip install --upgrade pip
python -m pip install -r "%~dp0requirements.txt"
echo.
echo Listo. Ahora descarga Brush y deja brush.exe en esta carpeta.
pause

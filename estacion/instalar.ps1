# a3Des · Instalador de la estación de reconstrucción (Windows)
$ErrorActionPreference = "Stop"
$aqui = Split-Path -Parent $MyInvocation.MyCommand.Path
Write-Host ""
Write-Host "=== a3Des · Instalación de la estación ===" -ForegroundColor Yellow

# 1. Tarjeta de video
Write-Host "`n[1/3] Tarjeta de video:"
try {
  Get-CimInstance Win32_VideoController | ForEach-Object {
    $gb = if ($_.AdapterRAM) { [math]::Round($_.AdapterRAM / 1GB, 1) } else { "?" }
    Write-Host ("   - " + $_.Name + "  (" + $gb + " GB informados)")
  }
  Write-Host "   Brush funciona con NVIDIA, AMD o Intel. Con tarjeta dedicada es mucho más rápido." -ForegroundColor Gray
} catch { Write-Host "   No se pudo leer la tarjeta de video." }

# 2. Python y dependencias
Write-Host "`n[2/3] Dependencias de Python…"
$py = (Get-Command python -ErrorAction SilentlyContinue)
if (-not $py) { Write-Host "   Falta Python. Instálalo desde https://www.python.org (marca 'Add Python to PATH') y vuelve a ejecutar." -ForegroundColor Red; exit 1 }
& python -m pip install --upgrade pip | Out-Null
& python -m pip install -r (Join-Path $aqui "requirements.txt")
if ($LASTEXITCODE -ne 0) { Write-Host "   Error instalando dependencias." -ForegroundColor Red; exit 1 }
Write-Host "   Listo." -ForegroundColor Green

# 3. Brush (entrenamiento del modelo fotorrealista)
Write-Host "`n[3/3] Brush (modelo fotorrealista)…"
$dest = Join-Path $aqui "brush.exe"
if (Test-Path $dest) { Write-Host "   Ya está instalado." -ForegroundColor Green }
else {
  try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    $rel = Invoke-RestMethod "https://api.github.com/repos/ArthurBrussee/brush/releases/latest" -Headers @{ "User-Agent" = "a3Des" }
    $asset = $rel.assets | Where-Object { $_.name -match "windows" -and $_.name -match "\.zip$" } | Select-Object -First 1
    if (-not $asset) { throw "No se encontró la versión de Windows en la última publicación de Brush." }
    Write-Host ("   Descargando " + $asset.name + " (" + $rel.tag_name + ")…")
    $zip = Join-Path $env:TEMP $asset.name
    Invoke-WebRequest $asset.browser_download_url -OutFile $zip
    $tmp = Join-Path $env:TEMP "brush_a3des"
    if (Test-Path $tmp) { Remove-Item $tmp -Recurse -Force }
    Expand-Archive $zip -DestinationPath $tmp
    $exe = Get-ChildItem $tmp -Recurse -Filter "brush*.exe" | Select-Object -First 1
    if (-not $exe) { throw "El archivo descargado no contiene brush.exe" }
    Copy-Item $exe.FullName $dest
    Write-Host ("   Brush " + $rel.tag_name + " instalado.") -ForegroundColor Green
  } catch {
    Write-Host ("   No se pudo descargar Brush automáticamente: " + $_.Exception.Message) -ForegroundColor Red
    Write-Host "   Descárgalo de https://github.com/ArthurBrussee/brush/releases y deja brush.exe en esta carpeta."
  }
}
Write-Host "`nInstalación terminada. Para reconstruir, arrastra el ZIP del escaneo sobre 'reconstruir.bat'." -ForegroundColor Yellow

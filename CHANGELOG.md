# Cambios de a3Des

Formato: versión · fecha · cambios. Ninguna versión cambia el formato de los datos sin migración: lo capturado con versiones anteriores sigue funcionando y verificándose.


## 0.13.3 — revisión completa antes de la prueba real
- Escaneo: la conversión de cada foto (millones de píxeles) salió del hilo de la cámara AR. Antes podía trabar la imagen y hacer perder el seguimiento en cada captura; ahora solo se copia la imagen en bloque y se procesa en segundo plano.
- Estación: después del ajuste de haces el modelo se vuelve a alinear con las posiciones medidas por ARCore (escala y vertical). Probado con ruido y deriva realistas: escala 0,6 % frente al marcador, piso a 5 mm.
- La ficha del escaneo muestra la resolución de las fotos.
- Si se niega el permiso de cámara, el mensaje dice cómo activarlo (antes decía que no había app de cámara).

## 0.13.2 · 18-12-2026 · Estación verificada contra Brush
- **Corregido (4 fallas que habrían impedido o degradado el modelo fotorrealista):**
  1. Brush elegía el modelo COLMAP auxiliar sin puntos 3D (desempate alfabético); ahora recibe una carpeta limpia con solo `images/` y `sparse/0`.
  2. Brush tomaba como semilla el último `.ply` de la carpeta (una nube auxiliar); ya no ve archivos ajenos.
  3. La ruta de exportación era relativa y Brush la resuelve desde otra carpeta; ahora es absoluta.
  4. Si Brush fallaba, la estación podía renombrar otro archivo como modelo; ahora solo entrega el modelo si Brush termina sin errores.
- La estación encuentra `brush.exe` en su propia carpeta aunque no esté en el PATH.
- Verificado con el lector COLMAP oficial de Brush (compilado desde su código): 2 cámaras, 54 fotos y 14.004 puntos leídos sin errores. Verificadas también las 25 funciones del puente app↔interfaz (nombres y cantidad de argumentos).

## 0.13.1 · 18-12-2026 · Estación para Windows
- `instalar_windows.bat`: muestra la tarjeta de video, instala las dependencias de Python y **descarga Brush automáticamente** (última versión para Windows).
- `reconstruir.bat`: arrastrar el ZIP del escaneo, o el ZIP junto con una carpeta de fotos de cámara o dron.
- Documentación: uso de fotos RGB de dron (sin las térmicas).

## 0.13 · 18-12-2026 · Fotos en 3D
- **Fotos en 3D:** al abrir un escaneo (*Registro › Ver en 3D*) se puede recorrer el sitio foto por foto. Cada fotografía aparece en la posición y dirección exactas donde se tomó (pose ARCore), alineada con los puntos, con transparencia ajustable y botones anterior/siguiente. Las posiciones de todas las fotos se marcan en celeste.
- El escaneo guarda copias livianas de las fotos (máx. 1024 px, hasta 150) con su pose e intrínsecos; los originales siguen en el paquete sellado.

## 0.12.4 · 18-12-2026 · Vista previa del escaneo
- **Ver en 3D** ahora muestra la vista previa como nube de puntos de colores leída directamente (sin depender del motor de splats), con la cantidad de puntos y avisos visibles si el escaneo no tiene vista previa o el archivo falta.
- El botón *Ver en 3D* aparece en todos los escaneos y explica por qué no hay vista previa cuando ARCore detectó muy pocos puntos.
- *Capturar vista* ya no tapa los avisos del visor.

## 0.12.3 · 18-12-2026 · Corrección crítica de la cámara
- **Corregido:** "Tomar foto" y "Grabar video" cerraban la app. La función del puente se llamaba a sí misma en vez de abrir la cámara (recursión infinita → `StackOverflowError`). Detectado gracias al registro de fallas de la 0.12.2.

## 0.12.2 · 18-12-2026 · Estabilidad
- La interfaz (WebView) ahora sobrevive a que el sistema mate su proceso por memoria (frecuente en EMUI con la cámara abierta): se recarga sola en vez de cerrar toda la app.
- Registro de fallas: si la app se cierra inesperadamente, al volver a abrirla muestra el detalle técnico con un botón para copiarlo.

## 0.12.1 · 18-12-2026 · Cámara integrada
- **Corrección:** al tomar fotos, la app abría la cámara del sistema y en equipos Huawei (EMUI) el sistema cerraba a3Des, perdiendo la foto. Ahora a3Des usa su **propia cámara** (CameraX): no sale de la app, permite **varias fotos o videos seguidos**, enfoque al tocar, zoom con pellizco, flash o linterna y video Full HD con audio (si se concede el permiso). Si la cámara integrada fallara, vuelve sola a la cámara del sistema.
- La app guarda el contexto de la captura (caso, plano, evidencia) si el sistema la reinicia.

## 0.12 · 18-12-2026 · Instrumento externo, cámara externa y marcadores
- **Medidas de control con instrumento externo** (Leica DISTO u otro): ingreso manual o importación de CSV (separador, coma decimal, columna y unidad detectados), vinculación a dos puntos del modelo con su diferencia, estadísticas de precisión (media, RMS y máximo), calibración de escala opcional, y registro en la bitácora, el informe y el JSON. Ver [docs/medidas-externas.md](docs/medidas-externas.md).
- **Estación:** fotos de cámara externa (`--fotos`) registradas sin mover las poses de ARCore, con huella y EXIF; **marcadores AprilTag** (`--marcador-cm`, `--ajustar-escala`) para verificar la escala; exportación **E57**.
- Hoja de marcadores imprimible (`marcador_escala.py`) y botón para guardarla desde el Registro.
- Prueba de interfaz: 29 comprobaciones (incluye los controles e importación de CSV).

## 0.11 · 18-12-2026
- Documentación de usuario: [manual de usuario](docs/manual-usuario.md) y [protocolo operativo](docs/protocolo-operativo.md) para el sitio del suceso.
- Corrección: la franja de datos de las vistas capturadas en el visor 3D decía "a3Des v0.8" fijo; ahora indica la versión real de la app. La prueba de interfaz comprueba que la versión de la interfaz y del APK coincidan.
- README reorganizado con índice de documentación; este registro de cambios.

## 0.10 · 18-12-2026 · Pruebas y robustez
- Pruebas unitarias JVM de huellas, cadena de bitácora y cifrado (`Integrity.kt` compartido); el APK no se publica si fallan.
- Prueba de la estación con escaneo sintético (16 comprobaciones) y de la interfaz en Chrome sin conexión (Playwright).
- Fuentes empaquetadas (sin Google Fonts); avisos visibles ante errores; informe y exportación informan sus fallas.
- Estación: paquete con archivos no declarados = no íntegro; mensajes claros ante ZIP dañado o sin manifiesto; comprobación de rutas corregida.

## 0.9 · 18-12-2026 · Informe pericial
- Informe PDF con portada, índice, metodología, matriz evidencia × plano, kárdex fotográfico por evidencia, mediciones AR, escaneos, reconstrucción 3D y anexos (huellas, firmas, bitácora, clave pública), paginación.
- Exportación JSON `a3des-cartiya-v1` registrada en la bitácora con su huella.

## 0.8 · 18-12-2026 · Visor forense 3D
- Capturar vista del visor como evidencia sellada (PNG, huella, firma).
- Trayectorias con cono de incertidumbre, vistas de testigo guardadas, anotaciones, distancias con componente horizontal y desnivel.
- VR (WebXR) a escala real calibrada.

## 0.7 · 18-12-2026 · Calidad del escaneo
- Rechazo de fotogramas borrosos o mal expuestos y de movimientos rápidos; anillo de cobertura y guía; límites de fotos, tiempo, espacio y memoria; vista previa mejorada.

## 0.6 · 18-12-2026 · Firma digital
- ECDSA P-256 con clave del Android Keystore (StrongBox/TEE, con atestación cuando existe) para cada captura y cada registro de bitácora; verificación en la app; exportación de clave pública y firmas; verificador independiente en Python.

## 0.5 · 18-12-2026 · Seguridad
- Bloqueo con huella/PIN, cifrado en reposo AES-256-GCM (Keystore) con migración automática, opción para impedir capturas de pantalla, respaldos desactivados.
- Corrección grave: three.js faltaba en el APK.

## 0.4.1 · 18-12-2026
- Vista previa 3D del escaneo en el teléfono, VR con joysticks, cuaderno Colab, visor web.

## 0.4 · 18-12-2026
- Medición AR en vivo, escaneo 3D guiado con poses ARCore, visor de Gaussian splats (Spark), estación COLMAP + Brush.

## 0.3 · 17-12-2026
- Identidad Umbral, casos, bitácora encadenada, protocolo de fijación e informe PDF.

## 0.2 · 17-12-2026
- Cámara forense con SHA-256, registro de custodia, medición en fotos y visor 3D con recorrido y VR de celular.

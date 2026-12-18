# Mejora nocturna · 18-12-2026

Registro de las sesiones automáticas de 01 a 07 h. Cada sesión lee este archivo, continúa lo pendiente y anota su avance.

## Estado inicial (00:20 h) · v0.4.1
- App: casos, bitácora encadenada, protocolo de fijación, informe PDF, medición AR, escaneo 3D guiado con vista previa, visor de splats con Caminar, giroscopio, VR de celular y WebXR con joysticks.
- Estación: COLMAP con poses ARCore validado con escaneo sintético (0,43 px, escala exacta). Brush no se ha probado en GPU real.
- Pendiente del usuario: activar GitHub Pages (Settings › Pages › Source: GitHub Actions) para el visor web público.
- Sin probar en equipo real: medición AR, escaneo, vista previa en el teléfono.

## Bitácora de la noche

### 01 h · Seguridad (v0.5) — completado
**Hecho**
- **Corrección crítica:** `three.module.js` y `three.core.js` (three r180) nunca se habían subido: la regla `build/` de `.gitignore` excluía `www/lib/three/build/`. El APK 0.4.1 cargaba la interfaz sin su módulo principal (pestañas, casos, registro y visor sin funcionar). Se agregaron desde npm (three@0.180.0, verificado que los addons ya incluidos son idénticos a r180) y la regla quedó en `/build/` y `/app/build/`.
- Bloqueo de la app con huella/rostro/PIN (androidx.biometric 1.1.0, `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`; Android 7–8 usa la pantalla de PIN del sistema). Pantalla de bloqueo propia; tiempo configurable (inmediato, 1, 5, 15 min); no re-bloquea al volver de cámara/AR/escaneo/compartir/imprimir salvo > 10 min. Activar/desactivar exige verificar identidad. `MainActivity` pasa a `FragmentActivity`.
- Cifrado en reposo AES-256-GCM con clave del Android Keystore (StrongBox si existe) para fichas `.json`, `cases.json` y cada línea de bitácora (`A3E1:` + Base64). Migración automática e idempotente antes de cargar la interfaz; sigue leyendo texto plano. Originales (jpg/mp4/zip) sin cifrar: su SHA-256 no cambia. Caché en memoria de fichas descifradas.
- FLAG_SECURE opcional (también en medición AR y escaneo). Depuración remota del WebView apagada por defecto (opcional). `allowBackup=false`.
- Tarjeta **Caso › Seguridad del equipo**; cambios y migración quedan en la bitácora; el informe agrega fila *Protección del equipo*.
- El workflow ya no publica el release `ultima` desde ramas distintas de `main`.
- Documentación: `docs/seguridad.md`; README sección v0.5.

**Probado**
- `node --check` del módulo; Playwright (Chrome headless, servido por HTTP) en modo navegador y con puente `A3` simulado: tarjeta, activar bloqueo, bitácora encadenada. Sin errores de página.
- Compilación en GitHub Actions (rama de prueba y main).

**Pendiente / riesgos**
- Sin probar en equipo real: bloqueo biométrico en el P30 Pro (EMUI 10/12), migración con datos reales. Si el Keystore de Huawei fallara, la app guarda en texto plano y lo informa en la tarjeta.
- Los metadatos cifrados quedan atados al teléfono: borrar datos de la app o cambiar de equipo los hace ilegibles (los originales y exportaciones siguen verificables). Documentado.
- Estado del visor 3D en `localStorage` aún sin cifrar.
- Pruebas automáticas del formato de cifrado: para el bloque de las 06 h.

### 02 h · Integridad avanzada (v0.6) — completado
**Hecho**
- `Signer.kt`: clave ECDSA P-256 en el Android Keystore (`a3des_sign_v1`), se intenta StrongBox + atestación → TEE + atestación → TEE. ID de clave = SHA-256 de la clave pública (SPKI DER).
- Cada captura firma el texto JSON exacto de su ficha; la ficha guarda `firma` {esquema, alg, clave, pub, firmadoEn, msg, sig}. Cada registro de bitácora firma `a3Des-bitacora-v1\n caseId\n i\n hash` y guarda `firma` {clave, sig}; la huella encadenada no cambia (compatibilidad total con bitácoras anteriores).
- Puente: `sigCheck`, `logSigCheck`, `sigInfo`, `exportKey` (PEM + ficha .json con cadena de atestación a Descargas/a3Des), `exportSig` (ARCHIVO.firma.json). `secGet` informa estado de la firma.
- Interfaz: Registro › Verificar incluye la firma; insignia "Firmada"; botón *Exportar firma*; bitácora muestra "firmado" y su verificación incluye firmas; tarjeta de seguridad con la clave y *Exportar clave pública*; informe con columna de firma, resumen de firmas y **Anexo 7** (ID y PEM de la clave).
- `estacion/verificar_firma.py`: verificador independiente (cryptography); la estación verifica `PAQUETE.zip.firma.json` si existe (`--clave`). `requirements.txt` + cryptography.
- Documentación: `docs/firma-digital.md`; README sección v0.6. Versión 0.6 (versionCode 6).

**Probado**
- `node --check` del módulo; Playwright (Chrome headless) con puente simulado: tarjeta de firma, exportar clave, verificar bitácora con firmas, verificar captura, exportar firma, informe con Anexo 7; y en modo navegador sin errores.
- Verificador Python con firmas sintéticas (texto estilo org.json de Android con `\/`): válido; clave distinta → NO VÁLIDO; ficha alterada → firma NO válida; archivo alterado → huella NO coincide. Integración en la estación OK.
- Compilación en GitHub Actions (rama `noche-02-firma`, luego main).

**Pendiente / riesgos**
- Sin probar en el P30 Pro: generación de la clave EC con atestación en el Keystore de Huawei (hay fallback sin atestación) e interoperabilidad real Java DER ↔ Python (es el formato estándar de `SHA256withECDSA`).
- No se firma retroactivamente lo capturado antes de la 0.6 (decisión deliberada: la fecha de firma sería engañosa).
- Si se borran los datos de la app, la clave se pierde: exportar y guardar la clave pública de cada equipo.
- El visor web público aún no verifica firmas (requiere convertir DER→P1363 para WebCrypto); posible mejora.
- El workflow "Visor web (GitHub Pages)" falla porque Pages no está activado (acción pendiente del usuario, no es un error del código).

### 03 h · Calidad de escaneo (v0.7) — completado
**Hecho**
- Control de calidad de cada foto candidata sobre el plano Y: nitidez (varianza del Laplaciano, umbral adaptativo = máx(8; 0,45 × mediana de las últimas 20), aceptación directa sobre 1000), luminancia media 40–225, saturados ≤ 30 %, negros ≤ 45 %. No se toman fotos con el equipo a > 0,7 m/s o > 70 °/s.
- Guía en pantalla: anillo de cobertura (12 direcciones de vista) + barras de inclinación (cenital/oblicua/horizontal), cronómetro activo, contador de descartes, motivo de cada descarte y del seguimiento perdido (`TrackingFailureReason`), sugerencias de lo que falta.
- Límites: 500 fotos, 25 min activos, 400 MB libres, 48 MB de memoria; al llegar se pausa y pide sellar.
- `scan.json`: `frames[].q` y resumen `quality` (aditivo, formato compatible). Resumen en la ficha (`calidad`), Registro, informe PDF y estación (`informe.json → escaneo.calidad`). Estación 0.7.
- Vista previa: hasta 80 fotos (la más nítida de cada tramo), color promediado ponderado por frontalidad/distancia/nitidez, tamaño de punto según distancia.
- `busy` se libera aunque falle la escritura del JPEG (antes podía bloquear el escaneo).
- Documentación: `docs/calidad-escaneo.md`; README sección v0.7. Versión 0.7 (versionCode 7).

**Probado**
- `node --check`; Playwright (Chrome headless) con puente simulado: Registro e informe muestran el resumen de calidad; sin errores de página. Fichas antiguas sin `calidad` no muestran nada extra.
- Métrica de nitidez reproducida en Python con imágenes sintéticas (nítida 558 → muy borrosa 168: rechazada por el umbral relativo).
- `py_compile` de la estación. Compilación en GitHub Actions (rama `noche-03-escaneo`, luego main).

**Pendiente / riesgos**
- Umbrales calibrados en teoría, no en el P30 Pro: si descarta demasiado (escenas oscuras o muy lisas), ajustar `SHARP_*` y los límites de luminancia en `ArScanActivity` (constantes al inicio).
- El anillo usa la dirección de la vista, no la posición alrededor de la evidencia; para escenas exteriores grandes podría complementarse con un mapa de recorrido.
- La estación aún no usa `q` para ponderar fotos en COLMAP/Brush (posible mejora).

### 04 h · Visor forense 3D (v0.8) — completado
**Hecho**
- **Capturar vista** (botón sobre el visor y en el panel): PNG de la vista actual con franja de datos (versión, fecha, caso, modelo, tipo de vista, escala). En Android se sella como evidencia con el nuevo puente `A3.saveCapture(kind, base64, extra)` → `finalizeCapture`: huella SHA-256, ficha cifrada `kind:"visor"` con objeto `visor` (modelo, vista, cámara, objetivo, FOV, conteos), firma ECDSA y registro en bitácora. Registro la muestra con insignia *Vista del visor 3D* (sin botón Medir); CSV de registro con tipo correcto; compartir/exportar con MIME `image/png`.
- **Trayectoria con incertidumbre**: diálogo al crearla (±°, por defecto 5°) y botón Editar; cono translúcido desde el impacto hacia el origen + anillo en el origen; lista con radio de incertidumbre en el origen y descripción.
- **Vistas de testigo guardadas** (T1, T2…) con altura de ojos y descripción propias, marcador en la escena, botón Ver para volver a esa vista.
- **Anotaciones** (herramienta Nota) ancladas a puntos, editables.
- Distancias con componente horizontal y desnivel. Deshacer/Borrar todo/planilla incluyen notas y testigos.
- **Informe**: nueva sección 5 *Reconstrucción 3D* (vistas capturadas en grilla + tablas de evidencias, distancias, trayectorias con incertidumbre, testigos y anotaciones de la escena abierta, excepto la de ejemplo). Secciones siguientes renumeradas (firma pasa a Anexo 8).
- **VR (WebXR)**: el mundo y sus marcas se escalan a metros calibrados durante la sesión (antes se veía en unidades del modelo si la escala no era 1) y la caminata usa velocidad real; se restaura al salir.
- `APP_VERSION` corregido (seguía en "0.6"); versión 0.8 (versionCode 8). Documentación: `docs/visor-forense.md`; README sección v0.8.

**Probado**
- `node --check` del módulo; Playwright (Chrome headless, servido por HTTP) en modo navegador y con puente `A3` simulado: herramientas nuevas, nota, testigo, trayectoria nueva con ±3°, captura (PNG válido con franja), Registro, informe con sección 5. Sin errores de página (solo falla Google Fonts por la red del entorno).
- Compilación en GitHub Actions (rama `noche-04-visor`, luego main).

**Pendiente / riesgos**
- Sin probar en el P30 Pro: captura con splats de Spark (se renderiza y lee el canvas en el mismo ciclo; si saliera negra, activar `preserveDrawingBuffer`).
- El estado del visor (`revive3d:*` en localStorage) sigue sin cifrar y no está ligado al caso: la sección 5 usa la escena abierta al generar el informe.
- `index.html` aún enlaza Google Fonts (sin conexión usa las fuentes locales o del sistema); revisar en el bloque de las 06 h.
- Sin herramientas de selección con los controles del casco WebXR (solo caminar y girar).

### 05 h · Informe pericial (v0.9) — completado
**Hecho**
- Informe PDF reestructurado (`repData()` verifica una vez y alimenta PDF y JSON; `buildReport()` arma el HTML): **portada** con unidad, datos del caso, fecha de emisión, identificador del informe (inicio de la huella final de la bitácora), conteo de material y sello de verificación verde/rojo; **índice** con enlaces; **3. Metodología y equipo**; **4. Protocolo** con matriz evidencia × plano (cuántas fotos o "falta"); **5. Kárdex fotográfico por evidencia** (fotos grandes 2 por fila, orden medio → primer plano → detalle, tipo/descripción/posición si la evidencia está marcada en la escena 3D, planos faltantes; al final la fijación general); **6. Mediciones AR**; **7. Escaneos 3D** con control de calidad; 8. Reconstrucción 3D; 9. Mediciones sobre imágenes; **Anexos A** (huellas completas, mismos N° que el kárdex), **B** (firma por captura con fecha y clave), **C** (bitácora), **D** (clave pública), **E** (referencia al JSON); firma y timbre; pie con caso y "Página X de Y" (márgenes de @page).
- **Exportar datos (JSON)** (Caso › Informe): esquema `a3des-cartiya-v1` (caso, integridad, evidencias con fotos por plano, capturas con GPS/huella/firma/medidas AR/escaneo, escena 3D con distancias, trayectorias con incertidumbre, testigos y anotaciones, mediciones en fotos, bitácora completa). Se guarda en Descargas/a3Des con `A3.saveFile` (sin cambios en Kotlin) y se registra en la bitácora con la SHA-256 del archivo. En navegador se descarga.
- "Caso creado" ya no dice "a3Des 0.6" fijo: usa la versión real. Versión 0.9 (versionCode 9, `APP_VERSION`).
- Documentación: `docs/informe-pericial.md`, `docs/datos-cartiya.md`; README sección v0.9.

**Probado**
- `node --check` del módulo; Playwright (Chromium headless, servido por HTTP) con puente `A3` simulado (5 capturas: foto general con firma, evidencias 1 y 2, medición AR, escaneo con calidad, una con huella alterada) y en modo navegador: informe con 14 secciones, 4 fotos en kárdex, faltantes y "HUELLA NO COINCIDE" marcados, sello rojo; PDF renderizado y revisado visualmente (8 páginas, pie con paginación). JSON válido; la cadena de la bitácora exportada se recalculó en Python y coincide. Sin errores de página.
- Compilación en GitHub Actions (rama `noche-05-informe`, luego main).

**Pendiente / riesgos**
- El esquema real de importación de CartiYA! no se conoce: el JSON es un formato base documentado; si CartiYA! exige otro (CSV/DXF), agregar un conversor.
- Con muchas fotos el kárdex incluye todas a buen tamaño: en el P30 Pro, revisar memoria y tiempo del diálogo de impresión con ~150 fotos. Si fuera lento, reducir a miniaturas.
- La paginación "Página X de Y" depende de la versión de Android System WebView (Chrome ≥ 131); si no la soporta, simplemente no aparece.
- La sección 8 y `escena3d` siguen usando la escena abierta en el visor (no ligada al caso), igual que en la v0.8.

### 06 h · Calidad y robustez (v0.10) — completado
**Hecho**
- `Integrity.kt`: algoritmos de integridad sin dependencias de Android (SHA-256 de archivos, huella encadenada de bitácora compatible con `JSON.stringify`, verificación de cadena, mensaje firmado, formato de cifrado `A3E1`). `MainActivity`, `ArScanActivity`, `Security` y `Signer` ahora usan este código (mismo resultado byte a byte; no cambia ningún formato).
- **Pruebas unitarias JVM** (`app/src/test/.../IntegrityTest.kt`, JUnit 4, 8 pruebas) con vectores calculados en Node.js; el workflow corre `testDebugUnitTest` antes de compilar: si fallan, no se publica el APK.
- **Prueba de la estación** (`pruebas/prueba_estacion.py`, 16 comprobaciones) con escaneo sintético: proyección exacta ARCore → COLMAP, verificación de paquetes (alterado, agregado, `../`, sin manifiesto, ZIP dañado), proyecto COLMAP, splat preliminar, firma ECDSA, vectores de bitácora.
- **Prueba de interfaz** (`pruebas/prueba_interfaz.mjs`, Playwright + Chrome, 23 comprobaciones) con red externa bloqueada, en modo navegador y con puente `A3` simulado.
- Nuevo workflow **Pruebas automáticas** (estación, sintaxis, interfaz).
- Sin conexión: Inter y Space Grotesk empaquetadas (OFL, npm @fontsource 5.1.0); eliminado el enlace a Google Fonts.
- Errores: aviso rojo en pantalla ante errores no capturados o archivos de la interfaz que no cargan; *Generar informe* y *Exportar datos* informan la falla en vez de quedar colgados.
- Estación 0.10: ZIP dañado o sin manifiesto → mensaje claro; archivos no declarados en el manifiesto → paquete **no íntegro** (antes pasaba); comprobación de rutas del ZIP corregida (comparaba por prefijo de texto).
- Accesibilidad: botones de plano con `aria-checked`. `__pycache__` fuera del repositorio (se colaba en a3Des-estacion.zip).
- Documentación: `docs/pruebas.md`; README sección v0.10. Versión 0.10 (versionCode 10).

**Probado**
- Local: `node --check`; prueba de interfaz 23/23 en Chromium; estación 16/16. Las pruebas Kotlin no se pudieron correr localmente (Maven Central bloqueado en este entorno): corrieron en GitHub Actions.
- GitHub Actions en la rama `noche-06-pruebas`: *Compilar APK* (con pruebas unitarias) y *Pruebas automáticas* en verde; luego main.

**Pendiente / riesgos**
- Las pruebas de Kotlin cubren los algoritmos, no el Keystore real ni el puente (requieren equipo o emulador; posible prueba instrumentada futura).
- El estado del visor 3D en localStorage sigue sin cifrar.
- No se midió rendimiento en el P30 Pro (informe con muchas fotos).

### 07 h · Cierre (v0.11) — completado
**Hecho**
- `docs/manual-usuario.md`: instalación, seguridad del equipo, caso, fotografía por planos, medición AR, escaneo 3D, registro y custodia, medición sobre fotos, visor forense, informe y JSON, estación, problemas frecuentes.
- `docs/protocolo-operativo.md`: propuesta de procedimiento en terreno (preparación con lista de chequeo, llegada, fijación por evidencia, medición y escaneo, cierre en el sitio, traspaso y respaldo, procesamiento en estación, informe, conservación y baja del equipo, limitaciones conocidas). Declara que complementa y no reemplaza la normativa institucional.
- `CHANGELOG.md` (0.2 → 0.11). README con índice de documentación, estado de validación y próximas versiones actualizadas (la exportación para CartiYA! ya estaba hecha).
- El paquete `a3Des-estacion.zip` incluye ahora el manual y el protocolo.
- **Revisión final — corrección:** la franja de datos de las vistas capturadas en el visor 3D decía `a3Des v0.8` fijo (también el texto inicial del encabezado). Ahora usa la versión real (`appVer()`). Nueva comprobación en la prueba de interfaz: versión de la interfaz = versión del APK y sin versión fija en la franja.
- Versión 0.11 (versionCode 11; `APP_VERSION`, `WEB_VER`, estación).

**Probado**
- `node --check` del módulo; prueba de interfaz 25/25 (Chromium sin conexión, modo navegador y puente simulado); estación 16/16; `py_compile`; YAML del workflow.
- GitHub Actions: ver resultado en el commit (Compilar APK con pruebas unitarias + Pruebas automáticas).

**Pendiente / riesgos (resumen de la noche)**
- Todo lo nuevo de la noche (bloqueo, cifrado, firma, calidad del escaneo, visor, informe) está probado en simulación y CI, **no en el P30 Pro**. Prioridad: instalar 0.11 y recorrer la lista de prueba del mensaje final.
- Validar precisión de medición AR y escala del escaneo contra huincha/instrumento calibrado antes de usarlas como medida única.
- Estado del visor 3D sin cifrar y no ligado al caso; sin sello de tiempo de tercero; visor web no verifica firmas.
- GitHub Pages sigue sin activar (acción del usuario): el flujo "Visor web" falla por eso.

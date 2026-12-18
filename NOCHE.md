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

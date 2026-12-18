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

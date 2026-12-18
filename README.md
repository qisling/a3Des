# a3Des

Sitio del suceso en 3D y realidad virtual, con cámara forense y cadena de custodia digital.

**App Android (APK):** https://github.com/qisling/a3des/releases/download/ultima/a3Des.apk
**Estación de reconstrucción (PC):** https://github.com/qisling/a3des/releases/download/ultima/a3Des-estacion.zip

## Documentación
- **[Manual de usuario](docs/manual-usuario.md)**: instalación, seguridad, caso, fotografía, medición, escaneo, visor, informe y estación.
- **[Protocolo operativo](docs/protocolo-operativo.md)**: uso en el sitio del suceso, cierre, traspaso y cadena de custodia digital.
- Técnica: [seguridad](docs/seguridad.md) · [firma digital](docs/firma-digital.md) · [calidad del escaneo](docs/calidad-escaneo.md) · [visor forense](docs/visor-forense.md) · [informe pericial](docs/informe-pericial.md) · [datos para CartiYA!](docs/datos-cartiya.md) · [pruebas](docs/pruebas.md) · [estación](estacion/LEEME.md)
- [Registro de cambios](CHANGELOG.md)

## Estado (v0.11)
Todas las funciones pasan pruebas automáticas (unitarias, estación e interfaz sin conexión) en cada envío. **Pendiente la validación en terreno** con el Huawei P30 Pro: bloqueo biométrico, firma en el Keystore de Huawei, umbrales de calidad del escaneo y rendimiento del informe con muchas fotos. Hasta contrastar las mediciones AR y 3D con instrumentos calibrados, úselas como apoyo y no como medida única.

## Flujo completo
1. **Sitio:** Registro › *Escanear sitio 3D*. La app captura fotos con la posición exacta de ARCore y sella el paquete con huellas SHA-256.
2. **Estación:** `reconstruir.bat paquete.zip` verifica la integridad, triangula a escala real (COLMAP) y entrena el modelo fotorrealista (Brush, Gaussian splatting).
3. **Revisión:** Escena 3D › *Abrir escaneo* › `a3des_escena.ply`. Se recorre a pie, con giroscopio, con visor de celular o con un casco VR.

## v0.2
- Cámara forense: cada foto o video recibe su huella SHA-256 al capturarse, con fecha, hora, GPS y equipo.
- Registro de cadena de custodia con verificación de integridad y exportación CSV.
- Medición en fotos y cuadros de video: referencia simple o rectificación de perspectiva con 4 puntos.
- Visor 3D (glb, obj, ply) con evidencias, distancias, trayectorias, vista de testigo y VR.
- Detección de capacidades del equipo (ARCore).

## v0.12
- Medidas de control con instrumento externo (Leica DISTO u otro, manual o CSV) para verificar y calibrar la escala: [docs/medidas-externas.md](docs/medidas-externas.md).
- Estación: fotos de cámara externa, marcadores AprilTag de escala y exportación E57 ([estacion/LEEME.md](estacion/LEEME.md)).

## v0.4
- Medición AR en vivo (ARCore, con profundidad si el equipo la tiene) guardada como foto con huella.
- Escaneo 3D guiado con poses métricas e intrínsecos de cámara.
- Visor fotorrealista de Gaussian splats (Spark): .ply, .spz, .splat, .ksplat.
- Estación de reconstrucción COLMAP + Brush, validada con escaneo sintético (error 0,43 px, escala exacta).

## v0.5 · Seguridad
- Bloqueo de la app con huella, rostro o PIN del teléfono (configurable en Caso › Seguridad del equipo).
- Cifrado en reposo AES-256-GCM con clave del Android Keystore para fichas de captura, casos y bitácoras, con migración automática de lo ya guardado. Los archivos originales no se cifran para que su SHA-256 siga verificable.
- Opción para impedir capturas de pantalla; depuración remota apagada; respaldos de Android desactivados.
- Corrección grave: la librería three.js no estaba incluida en el APK (la regla `build/` de .gitignore la excluía), lo que dejaba la interfaz sin funcionar.
- Detalle técnico: [docs/seguridad.md](docs/seguridad.md).

## v0.6 · Firma digital
- Cada captura (foto, video, medición AR, escaneo 3D) y cada registro de la bitácora se firman con ECDSA P-256 usando una clave del Android Keystore (StrongBox o TEE, con certificado de atestación cuando el equipo lo entrega).
- Verificación de firma en Registro, en la bitácora y en el informe PDF (nuevo Anexo 7 con la clave pública del equipo).
- Exportar la clave pública (Caso › Seguridad del equipo) y la firma de cada archivo (Registro › Exportar firma) para verificarlas fuera de la app con `estacion/verificar_firma.py`; la estación comprueba la firma del paquete de escaneo automáticamente.
- Lo capturado con versiones anteriores sigue funcionando y aparece como "sin firma"; no se firma retroactivamente.
- Esquema detallado: [docs/firma-digital.md](docs/firma-digital.md).

## v0.7 · Calidad del escaneo 3D
- Cada fotograma candidato se mide antes de guardarlo: nitidez (varianza del Laplaciano, con umbral que se adapta a la escena), luminancia media y porcentaje de píxeles saturados o negros. Se descartan las fotos movidas, oscuras o sobreexpuestas, y no se toman fotos mientras el teléfono se mueve demasiado rápido.
- Anillo de cobertura en pantalla (12 direcciones de vista y barras de inclinación cenital/oblicua/horizontal), cronómetro, contador de descartes y guía que indica qué falta (vistas cenitales, direcciones sin cubrir, motivo del seguimiento perdido).
- Límites de seguridad: 500 fotos, 25 minutos activos, espacio libre y memoria; al llegar a uno el escaneo se pausa y pide sellar.
- `scan.json` agrega la calidad de cada foto (`q`) y un resumen (`quality`); el resumen aparece en Registro, en el informe PDF y en el informe de la estación. Formato compatible con paquetes anteriores.
- Vista previa 3D mejorada: color promediado entre varias fotos (pesan más las frontales, cercanas y nítidas) y tamaño de cada punto según la distancia.
- Detalle: [docs/calidad-escaneo.md](docs/calidad-escaneo.md).

## v0.8 · Visor forense 3D
- **Capturar vista**: guarda lo que muestra el visor (con una franja con versión, fecha, caso, modelo, vista y escala) como evidencia sellada: archivo PNG original, huella SHA-256, ficha cifrada y firma ECDSA, igual que una foto. Aparece en Registro, en la bitácora y en el informe.
- **Trayectoria con incertidumbre**: cada trayectoria pide su error angular (±°, por defecto 5°) y lo dibuja como un cono desde el impacto hacia el origen, con el radio de incertidumbre en el punto de origen.
- **Vistas de testigo guardadas** (T1, T2…), con altura de ojos y descripción propias; se pueden volver a ver y capturar.
- **Anotaciones** de texto ancladas a puntos de la escena.
- Distancias con componente horizontal y desnivel.
- Informe: nueva sección **5. Reconstrucción 3D** con las vistas capturadas y las tablas de evidencias, distancias, trayectorias (con incertidumbre), testigos y anotaciones.
- VR con casco (WebXR): el modelo se muestra a escala real calibrada y la velocidad de caminata queda en metros reales.
- Detalle: [docs/visor-forense.md](docs/visor-forense.md).

## v0.9 · Informe pericial y datos estructurados
- Informe PDF con portada (identificador del informe y sello de verificación), índice, metodología y equipo, matriz evidencia × plano, **kárdex fotográfico por evidencia** con fotos grandes, sección de mediciones AR, sección de escaneos 3D, y anexos de huellas, firmas por captura, bitácora y clave pública; espacio para firma y timbre; número de página.
- **Exportar datos (JSON)** (Caso › Informe): esquema `a3des-cartiya-v1` para CartiYA! u otros sistemas, con caso, integridad, evidencias, capturas, escena 3D (distancias, trayectorias con incertidumbre, testigos, anotaciones), mediciones y bitácora completa; la exportación queda en la bitácora con la huella SHA-256 del archivo.
- Detalle: [docs/informe-pericial.md](docs/informe-pericial.md) y [docs/datos-cartiya.md](docs/datos-cartiya.md).

## v0.10 · Pruebas automáticas y robustez
- Pruebas en cada envío: unitarias de la app (huellas, cadena de bitácora, cifrado), estación con un escaneo sintético (poses, verificación de paquetes, firma) e interfaz en Chrome **sin conexión** (caso, bitácora, alteraciones, informe, JSON, accesibilidad). El APK no se publica si fallan las pruebas unitarias.
- Fuentes empaquetadas (sin Google Fonts), avisos visibles ante errores inesperados, informe y exportación que informan sus fallas, y estación que detecta archivos agregados al paquete.
- Detalle: [docs/pruebas.md](docs/pruebas.md).

## v0.11 · Documentación y cierre
- Manual de usuario y protocolo operativo en español; registro de cambios.
- Corrección: la franja de las vistas capturadas en el visor mostraba "v0.8" fijo; ahora usa la versión real.

## Próximas versiones
- Validación en terreno y calibración de umbrales con el P30 Pro.
- Ligar el estado del visor 3D al caso y cifrarlo.
- Verificación de firmas en el visor web y sello de tiempo de un tercero (RFC 3161).
- Reconstrucción directamente en el teléfono (Brush corre en Android).

## Recorrer la escena
- **Recorrer:** vista orbital (girar, acercar).
- **Caminar:** primera persona a altura de ojos, con joystick; arrastrar para mirar; tocar el piso para saltar a ese punto.
- **Mirar moviendo el teléfono:** usa el giroscopio.
- **VR con visor de celular:** pantalla dividida para visores tipo cartón; mantener presionado para avanzar hacia donde miras.
- **Meta Quest u otro casco:** abrir la versión web en el navegador del casco y usar el botón VR (WebXR).

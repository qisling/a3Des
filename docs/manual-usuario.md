# a3Des · Manual de usuario

Versión 0.11 · App Android, estación de reconstrucción (PC) y visor web.

a3Des ayuda a **fijar** el sitio del suceso (fotografía, video, medición, escaneo 3D) y a **reconstruirlo** en 3D, dejando cada archivo con huella SHA-256, firma digital y registro en una bitácora encadenada. Es una herramienta de apoyo: no reemplaza la fijación planimétrica, el acta ni los procedimientos institucionales vigentes (ver [protocolo-operativo.md](protocolo-operativo.md)).

---

## 1. Instalación

1. En el teléfono, descarga el APK: https://github.com/qisling/a3des/releases/download/ultima/a3Des.apk
2. Ábrelo y acepta *Instalar apps de origen desconocido* para el navegador o el gestor de archivos (solo la primera vez).
3. Al actualizar, instala el APK nuevo encima: los casos, capturas y bitácoras se conservan. **No desinstales** la app: borrar la app o sus datos elimina la clave de cifrado y la clave de firma del equipo (ver §10).
4. Requisitos: Android 7 o superior. Para *Medir en AR* y *Escanear sitio 3D* el equipo debe ser compatible con ARCore (Servicios de Google Play para RA). El Huawei P30 Pro es compatible; no tiene Depth API, así que la medición AR usa planos detectados.

## 2. Primer uso: seguridad del equipo

Pestaña **Caso › Seguridad del equipo**:

- **Bloquear la app con huella o PIN del teléfono**: recomendado. Elige cuándo volver a pedirla (inmediato, 1, 5 o 15 min). La app no se bloquea al volver de la cámara, AR o escaneo salvo que pasen más de 10 minutos.
- **Impedir capturas de pantalla**: evita capturas y oculta la vista previa en Recientes. Recomendado en terreno.
- **Depuración remota**: dejar apagada (solo soporte técnico).
- **Exportar clave pública**: guarda en *Descargas/a3Des* la clave pública con la que el teléfono firma. **Hazlo una vez por equipo** y entrégala a la unidad o al laboratorio: sirve para verificar las firmas fuera del teléfono.

La tarjeta indica si el cifrado en reposo y la firma están activos y si la clave está en hardware seguro (StrongBox o TEE). Detalle técnico: [seguridad.md](seguridad.md) y [firma-digital.md](firma-digital.md).

## 3. Crear el caso

**Caso › Nuevo caso** y completa: identificación, RUC, N° de parte o denuncia, delito o hecho, fecha y hora del hecho, dirección, comuna, tipo de sitio (cerrado, abierto, mixto, vehículo), llegada al sitio, clima e iluminación, perito a cargo, unidad y observaciones. El caso activo aparece en el encabezado; todas las capturas posteriores quedan asociadas a él.

La creación del caso abre su **bitácora inalterable**: cada acción queda registrada y encadenada con la huella de la anterior. *Verificar bitácora* recalcula la cadena y las firmas.

## 4. Fotografía y video forense

Pestaña **Registro**:

1. Elige el **plano**: General, Medio, Primer plano o Detalle con testigo métrico.
2. Escribe el **N° de evidencia** si la foto corresponde a una evidencia (déjalo vacío para la fijación general).
3. **Tomar foto** o **Grabar video**.

Cada archivo se guarda sin modificar, con su SHA-256, fecha, hora, GPS (si está activo), equipo, caso, plano y evidencia, firmado con la clave del teléfono. La tarjeta **Protocolo de fijación** (pestaña Caso) muestra qué planos faltan para cada evidencia.

Consejos: deja un testigo métrico en el piso antes del detalle; para medir después sobre la foto, toma el detalle lo más perpendicular posible.

## 5. Medición AR en vivo

**Registro › Medir en AR**. Mueve el teléfono lentamente hasta que se detecte el piso o la superficie; toca los puntos a medir. Al guardar se crea una foto con las medidas sobre la imagen, sellada como cualquier captura. La precisión depende de la luz y la textura (en superficies lisas o brillantes puede no detectar planos). Use la huincha como respaldo para medidas críticas.

## 6. Escaneo 3D del sitio

**Registro › Escanear sitio 3D**:

- Camina **despacio** alrededor del sitio; la app solo guarda fotos nítidas y bien expuestas y descarta las movidas (verás el contador de descartes y el motivo).
- El **anillo de cobertura** muestra las direcciones ya fotografiadas; las barras indican vistas cenitales, oblicuas y horizontales. Sigue la guía de lo que falta.
- Rodea cada evidencia a dos alturas (pecho y rodilla). Evita espejos, vidrios y muros lisos sin textura.
- Entre 80 y 250 fotos suelen bastar para una habitación. Límites: 500 fotos, 25 minutos, espacio y memoria; al llegar a uno el escaneo se pausa.
- **Terminar y sellar** genera un ZIP con manifiesto de huellas, poses de la cámara y vista previa 3D. Luego **Guardar en Descargas** para llevarlo a la estación.

Detalle: [calidad-escaneo.md](calidad-escaneo.md).

## 7. Registro y cadena de custodia

En **Registro** aparecen todas las capturas del caso:

- **Verificar**: recalcula la SHA-256 del archivo y comprueba la firma. *Íntegro* y *Firmada* significan que el archivo no cambió desde la captura.
- **Compartir**, **Guardar en Descargas**, **Exportar firma** (archivo `.firma.json` para verificar fuera de la app).
- **Medir**: abre la foto en la pestaña Fotos.
- **Exportar registro (CSV)**: planilla con todas las capturas y huellas.

Al copiar archivos a un pendrive o al computador, copie también el `.firma.json` y la clave pública del equipo.

## 8. Medición sobre fotos

Pestaña **Fotos**: abre una foto (o captura un cuadro de un video) y elige:

- **Rectificar plano** (recomendado): toca las 4 esquinas de un rectángulo conocido (hoja carta 21,6 × 27,9 cm, baldosa, testigo) e ingresa sus medidas. Corrige la perspectiva en todo ese plano.
- **Referencia**: dos extremos de una medida conocida; precisa solo con foto perpendicular.
- **Medir**: dos puntos. La medida solo es válida **sobre el mismo plano** de la referencia.

Cada calibración y medición queda en la bitácora.

## 9. Escena 3D (visor forense)

**Escena 3D › Abrir escaneo** abre el modelo (`.ply`, `.spz`, `.splat`, `.ksplat`, `.glb`, `.obj`). *Escena de ejemplo* sirve para practicar.

Herramientas:

| Herramienta | Uso |
|---|---|
| **Escala** | Toca dos puntos de medida conocida para calibrar. Obligatorio si el modelo no viene de la estación (que ya entrega metros reales). |
| **Evidencia** | Marca una evidencia sobre la superficie, con tipo y descripción. |
| **Medir** | Distancia entre dos puntos, con componente horizontal y desnivel. |
| **Trayectoria** | Toca origen e impacto; indica el error angular (±°). Se dibuja un cono de incertidumbre. |
| **Testigo** | Toca el piso donde estaba el testigo: se ve desde su altura de ojos; la vista queda guardada (T1, T2…). |
| **Nota** | Anotación de texto anclada a un punto. |
| **Capturar vista** | Guarda lo que muestra el visor como evidencia sellada (PNG con franja de datos, huella y firma). |

Formas de recorrer: orbital; **Caminar** (primera persona con joystick); **Mirar moviendo el teléfono** (giroscopio); **VR con visor de celular**; casco VR (Meta Quest) desde la versión web con el botón VR.

Importante: la reconstrucción 3D es una representación aproximada. Las trayectorias y vistas de testigo son hipótesis de trabajo, no conclusiones; indíquelo así en el informe. Detalle: [visor-forense.md](visor-forense.md).

## 10. Informe pericial y datos estructurados

**Caso › Informe**:

- **Generar informe PDF**: portada con identificador y sello de verificación, índice, antecedentes, resumen de integridad, metodología, matriz evidencia × plano, kárdex fotográfico por evidencia, mediciones AR, escaneos, reconstrucción 3D, mediciones sobre imágenes y anexos (huellas, firmas, bitácora, clave pública). Se abre el diálogo de impresión: elija *Guardar como PDF*.
- **Exportar datos (JSON)**: los mismos datos en formato estructurado `a3des-cartiya-v1` para CartiYA! u otros sistemas. La exportación queda en la bitácora con su huella.

Revise siempre el sello de la portada: si está **rojo**, algún archivo o registro no coincide; el informe indica cuál. Detalle: [informe-pericial.md](informe-pericial.md), [datos-cartiya.md](datos-cartiya.md).

## 11. Estación de reconstrucción (PC)

Descarga: https://github.com/qisling/a3des/releases/download/ultima/a3Des-estacion.zip

1. Instala Python 3.10+, ejecuta `instalar_windows.bat` y deja `brush.exe` en la carpeta.
2. Arrastra el ZIP del escaneo sobre `reconstruir.bat`.
3. La estación **verifica el paquete** (detiene el proceso si hay fotos alteradas, faltantes o agregadas), triangula a escala real con COLMAP y entrena el modelo fotorrealista con Brush.
4. Para comprobar también la firma: `python a3des_estacion.py paquete.zip --clave clave_publica.pem` (con el `paquete.zip.firma.json` al lado).
5. Abre `a3des_escena.ply` en el visor. `informe_reconstruccion.json` deja las huellas de entrada y salida.

Sin tarjeta gráfica: `estacion/a3Des_Colab.ipynb` entrena en Google Colab (**no subir evidencia real de casos a servicios externos** sin autorización institucional).

Verificar una firma fuera de la app: `python verificar_firma.py ARCHIVO --clave clave_publica.pem`.

## 12. Problemas frecuentes

| Problema | Qué hacer |
|---|---|
| No abre *Medir en AR* o *Escanear sitio 3D* | Instale o actualice *Servicios de Google Play para RA* desde la tienda. |
| El escaneo descarta muchas fotos | Más luz, movimiento más lento, apuntar a zonas con textura. |
| Se pierde el seguimiento AR | Volver despacio a una zona ya vista; evitar cubrir la cámara. |
| Aviso rojo en la parte superior | Un error inesperado; anote el texto y reinicie la app. Los datos guardados no se pierden. |
| "HUELLA NO COINCIDE" | El archivo cambió después de la captura. No lo use como original; registre la novedad. |
| "Sin firma" | Captura hecha con una versión anterior a la 0.6; su huella sigue siendo válida. |
| La app pide huella al volver | Es el bloqueo configurado; ajuste el tiempo en Seguridad del equipo. |
| Cambio de teléfono | Los originales y exportaciones siguen verificables, pero las fichas cifradas no se pueden leer en otro equipo: exporte informe, JSON y archivos antes del cambio. |

# a3Des · Estación de reconstrucción 3D

Convierte el **paquete de escaneo** que genera la app (`a3des_SCAN_*.zip`) en un **sitio del suceso 3D a escala real**, listo para recorrer en a3Des o en un visor de realidad virtual.

## Qué hace
1. **Verifica la integridad:** compara cada foto con su huella SHA-256 del manifiesto. Si algo fue alterado, lo informa.
2. **Geometría a escala real:** usa las posiciones de ARCore registradas en el teléfono, más COLMAP, para triangular el sitio **en metros** y con el piso horizontal.
3. **Modelo fotorrealista:** entrena un *Gaussian splat* con **Brush**, que funciona con tarjetas NVIDIA, AMD o Intel, sin CUDA.
4. **Informe:** `informe_reconstruccion.json` registra las huellas de entrada y de salida, para mantener la cadena de custodia.

## Instalación (Windows, una sola vez)
1. Instala **Python 3.10 o superior** desde https://www.python.org (marca **"Add Python to PATH"**). Si ya lo tienes, salta este paso.
2. Descomprime `a3Des-estacion.zip` en una carpeta, por ejemplo `C:\a3Des`.
3. Haz doble clic en **`instalar_windows.bat`**. Muestra tu tarjeta de video, instala las dependencias y **descarga Brush automáticamente**.

## Uso
1. En la app: **Registro › Escanear sitio 3D**. Recorre el sitio lentamente y toca **Terminar y sellar**.
2. Toca **Guardar en Descargas** y copia el ZIP al computador.
3. Arrastra el ZIP sobre **`reconstruir.bat`**. Para sumar fotos de la cámara o del dron, selecciona **el ZIP y la carpeta de fotos a la vez** y arrástralos juntos. O ejecuta:
   ```
   python a3des_estacion.py a3des_SCAN_20261218_101500.zip
   ```
4. Abre `a3des_escena.ply` (o `a3des_preliminar.ply` si no usaste Brush) en **a3Des › Escena 3D › Abrir escaneo**.
5. Para verlo en un casco (Meta Quest), abre la versión web de a3Des en el navegador del casco y toca **VR**.

## Fotos de cámara externa o dron (opcional)
También sirven las fotos **RGB del dron** (por ejemplo la cámara gran angular o zoom de un Zenmuse H20T/H30T). No mezcles las imágenes térmicas: déjalas fuera de la carpeta. Para sitios abiertos, el dron aporta la vista cenital y el teléfono los detalles a nivel de piso.

Puedes complementar el escaneo del teléfono con fotos de una **cámara réflex o mirrorless**. Dan más detalle y mejor color en las evidencias.
```
python a3des_estacion.py paquete.zip --fotos carpeta_fotos
```
- La estación registra las fotos en el modelo **sin mover las poses de ARCore**, así que se mantiene la escala real. Informa cuántas se registraron y el desplazamiento de ARCore, que debe ser 0.
- Cada foto queda con su huella SHA-256 y sus datos EXIF (marca, modelo, lente, fecha) en `informe_reconstruccion.json`.
- Si usas dos cámaras, pon cada una en su propia subcarpeta (por ejemplo `fotos/reflex/` y `fotos/gran_angular/`).
- Deben **superponerse** con el escaneo: fotografía las mismas zonas, no solo detalles aislados. Usa enfoque fijo y sin zoom digital.
- Prueba sintética: 14 de 14 fotos registradas, posición con 1,6 mm de error medio y focal estimada correcta.

## Marcadores de escala (AprilTag)
1. Imprime `a3des_marcadores_10cm.pdf` al **100 %** (sin "ajustar a la página") y comprueba con una huincha que la regla mida 10 cm. Para exteriores usa `a3des_marcador_15cm.pdf`. Para generar otros tamaños: `python marcador_escala.py --lado 12 --ids 0 1 2`.
2. Deja la hoja plana en el sitio, lejos de las evidencias, y que salga en varias fotos del escaneo, de cerca.
3. La estación los busca sola (`--marcador-cm 10` por defecto), triangula sus esquinas y compara el lado medido con el impreso. Informa el error de escala del modelo.
4. Con `--ajustar-escala` aplica la corrección. Úsalo solo si 2 o más marcadores coinciden en el error.

Prueba sintética: marcador de 10 cm medido en 9,97 cm (−0,3 %), con su centro a 1,5 mm de la posición real.

## Exportación E57
La estación también genera `a3des_puntos.e57` (nube de puntos con color, en metros), que abre en FARO SCENE/Zone, Leica Cyclone y CloudCompare.

## Consejos de captura
- Recorre el sitio despacio, sin movimientos bruscos, con buena luz.
- Da una vuelta completa a cada evidencia, a dos alturas (pecho y rodilla).
- Evita apuntar a superficies lisas sin textura (muros blancos lisos, vidrios, espejos).
- Entre 80 y 250 fotos dan buenos resultados para una habitación.

## Validación
El pipeline se probó con un escaneo sintético de una sala de 6 × 5 × 2,5 m: la geometría salió con un error de reproyección de 0,43 px y los muros quedaron en ±3,00 m y ±2,50 m, con el piso en 0,00 m. Es decir, la escala métrica es exacta.

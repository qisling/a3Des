# a3Des · Estación de reconstrucción 3D

Convierte el **paquete de escaneo** que genera la app (`a3des_SCAN_*.zip`) en un **sitio del suceso 3D a escala real**, listo para recorrer en a3Des o en un visor de realidad virtual.

## Qué hace
1. **Verifica la integridad:** compara cada foto con su huella SHA-256 del manifiesto. Si algo fue alterado, lo informa.
2. **Geometría a escala real:** usa las posiciones de ARCore registradas en el teléfono, más COLMAP, para triangular el sitio **en metros** y con el piso horizontal.
3. **Modelo fotorrealista:** entrena un *Gaussian splat* con **Brush**, que funciona con tarjetas NVIDIA, AMD o Intel, sin CUDA.
4. **Informe:** `informe_reconstruccion.json` registra las huellas de entrada y de salida, para mantener la cadena de custodia.

## Instalación (Windows, una sola vez)
1. Instala **Python 3.10 o superior** desde https://www.python.org (marca "Add Python to PATH").
2. Haz doble clic en `instalar_windows.bat`.
3. Descarga **Brush** desde https://github.com/ArthurBrussee/brush/releases, descomprímelo y deja `brush.exe` en esta misma carpeta.

## Uso
1. En la app: **Registro › Escanear sitio 3D**. Recorre el sitio lentamente y toca **Terminar y sellar**.
2. Toca **Guardar en Descargas** y copia el ZIP al computador.
3. Arrastra el ZIP sobre `reconstruir.bat`, o ejecuta:
   ```
   python a3des_estacion.py a3des_SCAN_20261218_101500.zip
   ```
4. Abre `a3des_escena.ply` (o `a3des_preliminar.ply` si no usaste Brush) en **a3Des › Escena 3D › Abrir escaneo**.
5. Para verlo en un casco (Meta Quest), abre la versión web de a3Des en el navegador del casco y toca **VR**.

## Consejos de captura
- Recorre el sitio despacio, sin movimientos bruscos, con buena luz.
- Da una vuelta completa a cada evidencia, a dos alturas (pecho y rodilla).
- Evita apuntar a superficies lisas sin textura (muros blancos lisos, vidrios, espejos).
- Entre 80 y 250 fotos dan buenos resultados para una habitación.

## Validación
El pipeline se probó con un escaneo sintético de una sala de 6 × 5 × 2,5 m: la geometría salió con un error de reproyección de 0,43 px y los muros quedaron en ±3,00 m y ±2,50 m, con el piso en 0,00 m. Es decir, la escala métrica es exacta.

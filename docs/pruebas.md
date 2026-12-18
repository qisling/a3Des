# Pruebas automáticas (v0.10)

Cada envío al repositorio ejecuta tres grupos de pruebas en GitHub Actions. Si alguna falla, el APK **no se publica** (pruebas unitarias) o el flujo queda en rojo (interfaz y estación), de modo que un error que pueda afectar la verificación de evidencia se detecta antes de llegar al teléfono.

| Flujo | Qué prueba | Archivo |
|---|---|---|
| **Compilar APK** → *Pruebas unitarias y compilación* | Huella SHA-256 (vectores conocidos y archivos grandes), huella encadenada de la bitácora idéntica a la de la interfaz (incluye tildes, comillas, saltos de línea, caracteres de control y emojis), detección de registros alterados, quitados o reordenados, mensaje firmado de bitácora, formato de cifrado `A3E1` (ida y vuelta, IV distinto, rechazo de bloque alterado y de clave incorrecta). | `app/src/test/java/cl/a3des/app/IntegrityTest.kt` |
| **Pruebas automáticas** → *Estación* | Conversión de poses ARCore → COLMAP con un escaneo sintético (el punto observado se proyecta exactamente al centro de cada foto y se conserva la escala), paquete íntegro, foto alterada, **foto agregada fuera del manifiesto**, rutas `../`, paquete sin manifiesto, ZIP dañado, proyecto COLMAP, splat preliminar, firma ECDSA (válida, archivo alterado, ficha alterada) y huella de bitácora con los mismos vectores que la app. | `pruebas/prueba_estacion.py` |
| **Pruebas automáticas** → *Interfaz* | Sintaxis del módulo; en Chrome sin ventana y **con toda la red externa bloqueada**: arranque sin errores, fuentes locales, pestañas, creación de caso, bitácora encadenada (recalculada fuera del navegador), detección de alteración, exportación JSON `a3des-cartiya-v1` verificable, informe pericial, aviso visible si falta un archivo de la interfaz, controles con nombre accesible, y el mismo flujo con el puente `A3` del teléfono simulado. | `pruebas/prueba_interfaz.mjs` |

## Ejecutar en un PC

```bash
# Interfaz (requiere Node 18+ y Chrome)
cd pruebas && npm init -y && npm install playwright@1.63.0 && cd ..
CHROME=/usr/bin/google-chrome node pruebas/prueba_interfaz.mjs

# Estación
pip install numpy cryptography
python pruebas/prueba_estacion.py

# Pruebas unitarias de la app (requiere Android SDK)
gradle testDebugUnitTest
```

## Diseño

- Los algoritmos de integridad de la app están en un solo archivo sin dependencias de Android (`Integrity.kt`), usado por la captura, el escaneo, el cifrado y la firma. Así las pruebas ejercitan el mismo código que corre en el teléfono.
- Los valores esperados de la bitácora se calcularon con Node.js (`JSON.stringify` + SHA-256), es decir, con el algoritmo de la interfaz, y se repiten en las pruebas de Kotlin y de Python: las tres implementaciones deben coincidir byte a byte.
- Ninguna prueba usa datos reales de casos.

## Robustez agregada en esta versión

- La interfaz ya no depende de Google Fonts: Inter y Space Grotesk van empaquetadas (licencia OFL, `www/fonts/`). Funciona igual sin conexión.
- Errores inesperados se muestran en un aviso rojo en pantalla (antes la interfaz podía quedar en blanco o a medias sin explicación). Si falta un archivo de la interfaz, el aviso lo nombra.
- *Generar informe* y *Exportar datos* informan el error si algo falla, en vez de quedar en "Verificando…".
- La estación rechaza con un mensaje claro un ZIP dañado o sin `manifest.json`, marca como **no íntegro** un paquete con archivos agregados que no están en el manifiesto, y corrige la comprobación de rutas del ZIP (antes comparaba por prefijo de texto).
- Los botones de plano fotográfico declaran `aria-checked` (lectores de pantalla).

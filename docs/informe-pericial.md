# Informe pericial (v0.9)

**Caso › Informe › Generar informe PDF** arma el informe del caso activo. Antes de escribirlo, la app vuelve a calcular la huella SHA-256 de cada archivo, verifica cada firma ECDSA y recorre la bitácora completa; el resultado de esa verificación es lo que se imprime.

## Estructura
| Parte | Contenido |
|---|---|
| Portada | Unidad, título del caso, RUC, parte, delito, fecha del hecho, dirección, perito, fecha de emisión, **identificador del informe** (12 primeros caracteres de la huella final de la bitácora), conteo de material y sello de verificación (verde si todo verifica; rojo con el detalle si algo no coincide). |
| Índice | Enlaces a cada sección (funcionan en el PDF). |
| 1. Antecedentes del caso | Ficha del caso y observaciones. |
| 2. Resumen de integridad | Archivos íntegros, importados, bitácora, firmas de capturas y de bitácora, protección del equipo, huella final de la bitácora. |
| 3. Metodología y equipo | Equipo y versión, cómo se calculan huellas, firmas y bitácora, protocolo fotográfico y métodos de medición. |
| 4. Protocolo de fijación | Fotos por plano y matriz evidencia × plano con lo que falta. |
| 5. Kárdex fotográfico | Por cada evidencia: tipo y descripción (si está marcada en la escena 3D), posición 3D, planos faltantes y sus fotografías en orden medio → primer plano → detalle, con fecha, GPS, medición AR, huella abreviada, estado e indicación de firma. Al final, la fijación general (fotos sin número de evidencia). |
| 6. Mediciones AR | Cada foto con medición ARCore: medidas, método (con o sin profundidad), estado. |
| 7. Escaneos 3D | Paquetes con fotos, puntos, control de calidad y huella. |
| 8. Reconstrucción 3D | Vistas capturadas del visor, evidencias, distancias, trayectorias con incertidumbre, testigos y anotaciones de la escena abierta. |
| 9. Mediciones sobre imágenes | Medidas hechas en la pestaña Fotos en la sesión. |
| Anexo A | Registro de capturas con huella SHA-256 completa (los N° de fotografía son los mismos del kárdex). |
| Anexo B | Estado de la firma de cada captura (fecha de firma, clave) y resumen de firmas de la bitácora. |
| Anexo C | Bitácora completa. |
| Anexo D | Clave pública del equipo (ID y PEM). |
| Anexo E | Referencia a la exportación JSON (`docs/datos-cartiya.md`). |
| Cierre | Espacio para firma y timbre del perito. |

El pie de página muestra el caso y "Página X de Y" (si la versión de Android System WebView del teléfono lo permite; en versiones antiguas se omite sin afectar el contenido).

## Recomendaciones de uso
- Asigne el **número de evidencia** antes de fotografiar cada indicio (Registro › Evidencia N°) y elija el **plano**: el kárdex y la matriz dependen de esos dos datos.
- Si usará la sección 8, abra en el visor la escena del caso con sus marcas antes de generar el informe.
- Genere el informe y la exportación JSON al cerrar la fijación: ambos quedan en la bitácora, y el identificador del informe cambia si después se agregan registros.
- El informe es un producto de la app; el respaldo pericial son los archivos originales con sus huellas y firmas. Entréguelos junto al PDF y la clave pública del equipo.

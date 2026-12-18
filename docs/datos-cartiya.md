# Datos estructurados para CartiYA! · esquema `a3des-cartiya-v1` (v0.9)

**Caso › Informe › Exportar datos (JSON)** genera un archivo `a3des_<RUC>_<AAAAMMDD>_<HHMM>.json` en *Descargas/a3Des* con los mismos datos del informe PDF del caso activo, ya verificados (huellas, firmas y bitácora se comprueban al exportar). Sirve para cargar la fijación en CartiYA! u otro sistema de planimetría o gestión de casos sin transcribir a mano.

La exportación queda en la bitácora del caso como *Exportación de datos estructurados*, con la ruta y la **huella SHA-256 del archivo JSON**. Así se puede demostrar después que el archivo entregado es el mismo que generó la app.

> El JSON no contiene las fotografías: las referencia por nombre de archivo y huella SHA-256. Las imágenes se entregan aparte (Registro › Compartir o Guardar en Descargas) y se verifican contra `capturas[].sha256`.

## Convenciones
| Campo | Convención |
|---|---|
| Codificación | UTF-8, JSON con sangría de 2 espacios |
| Fechas | ISO 8601 con zona horaria local del teléfono (`2026-12-18T01:05:00-03:00`) |
| Longitudes | metros (`m`), con 4 decimales como máximo |
| Ángulos | grados |
| GPS | WGS84, grados decimales; `precision_m` = radio de precisión informado por Android |
| Coordenadas 3D | `[x, y, z]` en metros del modelo calibrado: origen al centro del modelo sobre el piso, **Y vertical hacia arriba**; azimut medido desde −Z en sentido horario visto desde arriba. No es el norte geográfico salvo que el modelo se haya orientado. |
| Huellas | SHA-256 en hexadecimal minúscula |
| Campos ausentes | `""`, `null` o `[]`; nunca se omiten las claves de primer nivel |

## Estructura de primer nivel
```json
{
  "esquema": "a3des-cartiya-v1",
  "generado": "2026-12-18T05:04:57-03:00",
  "app": {"nombre": "a3Des", "version": "0.9"},
  "equipo": {"modelo": "HUAWEI VOG-L29", "android": "10"},
  "unidades": {"longitud": "m", "angulo": "grados", "gps": "WGS84 grados decimales", "hash": "SHA-256 hexadecimal"},
  "caso": {…},
  "integridad": {…},
  "evidencias": […],
  "capturas": […],
  "escena3d": {…} | null,
  "medicionesFoto": […],
  "bitacora": […]
}
```

### `caso`
`id`, `creado` y todos los campos de la ficha del caso: `titulo`, `ruc`, `parte`, `delito`, `fechaHecho`, `direccion`, `comuna`, `tipoSitio`, `llegada`, `clima`, `perito`, `unidad`, `notas` (texto; `""` si no se llenó).

### `integridad`
| Campo | Significado |
|---|---|
| `capturas` | archivos capturados con a3Des en el caso |
| `integras` | de ellos, cuántos conservan la huella registrada al capturarse |
| `importadas` | archivos importados (su huella se calculó al importarlos) |
| `firmas.total`, `firmas.validas` | capturas con firma ECDSA y cuántas verifican |
| `bitacora.integra`, `registros`, `rotaEn`, `huellaFinal` | resultado de recorrer la cadena; `rotaEn` es el registro donde se rompe (o `null`) |
| `bitacora.firmas` | `{n, validas, sinFirma, otraClave, invalidas[]}` o `null` fuera de la app |
| `clavePublica` | `{id, pem, hardware, atestada}` de la clave del equipo, o `null` |

### `evidencias[]`
Una entrada por número de evidencia usado en fotografías o marcado en la escena 3D abierta.
```json
{"numero": "1", "tipo": "Vainilla", "descripcion": "9 mm junto al sofá",
 "posicion_m": [1.234, 0.01, -0.5],
 "fotografias": [2, 3],
 "planos": {"General": [], "Medio": [2], "Primer plano": [3], "Detalle con testigo métrico": []}}
```
`fotografias` y `planos` usan el número `n` de `capturas[]` (el mismo N° de fotografía del informe PDF). `tipo`, `descripcion` y `posicion_m` vienen de la escena 3D y quedan vacíos si la evidencia no está marcada en el modelo.

### `capturas[]`
```json
{"n": 3, "archivo": "IMG_20261218_010600.jpg", "tipo": "photo", "descripcion": "Fotografía con medición AR",
 "origen": "a3Des", "fecha": "2026-12-18T01:06:00-03:00",
 "gps": {"lat": -33.45, "lon": -70.66, "precision_m": 5},
 "equipo": "HUAWEI VOG-L29", "plano": "Primer plano", "evidencia": "1",
 "sha256": "…", "integridad": "Íntegro",
 "firma": {"estado": "valida", "clave": "…", "firmadoEn": "…"},
 "medicionesAR": [{"n": 1, "metros": 0.234}], "profundidad": false,
 "escaneo": null, "visor": null}
```
- `tipo`: `photo`, `video`, `scan` (paquete ZIP de escaneo 3D) o `visor` (vista capturada del visor 3D).
- `integridad`: `Íntegro`, `HUELLA NO COINCIDE`, `Archivo no encontrado` o `Importado: huella calculada al importar`.
- `firma.estado`: `valida`, `valida_otra` (firmada por otro equipo), `sin_firma`, `invalida`, `no_coincide`, `error`; `firma` es `null` en importados o fuera de la app.
- `escaneo`: `{fotos, puntos, calidad}` con el resumen de calidad del escaneo (ver `docs/calidad-escaneo.md`).
- `visor`: datos de la vista capturada (modelo, tipo de vista, cámara, objetivo, campo visual).

### `escena3d`
`null` si no hay una escena del caso con marcas abierta en el visor al exportar (la escena de ejemplo nunca se exporta). Si existe:
| Campo | Contenido |
|---|---|
| `modelo`, `escala`, `sistema` | nombre del modelo, factor de calibración aplicado y descripción del sistema de coordenadas |
| `distancias[]` | `{desde, hasta, metros, horizontal_m, desnivel_m}` |
| `trayectorias[]` | `{n, origen, impacto, elevacion_grados, azimut_grados, largo_m, incertidumbre_grados, radio_en_origen_m, descripcion}`; elevación positiva hacia arriba en el sentido origen → impacto; `radio_en_origen_m = largo × tan(incertidumbre)` |
| `testigos[]` | `{n, posicion_m, altura_ojos_m, descripcion}` (posición sobre el piso) |
| `anotaciones[]` | `{texto, posicion_m}` |

### `medicionesFoto[]`
Mediciones hechas en la pestaña Fotos durante la sesión: `{imagen, metodo: "rectificacion" | "referencia" | "sin_escala", referencia, medidas_m[]}`. Solo son válidas en el plano de la referencia.

### `bitacora[]`
Copia completa de la bitácora: `{i, ts, accion, detalle, prev, hash, firmado, ilegible}`. Con `prev` y `hash` un tercero puede recalcular la cadena: `hash = SHA-256(JSON.stringify([i, ts, caseId, accion, detalle, prev]))` con `caseId = caso.id` (el arreglo se serializa como JSON compacto, sin espacios). La firma de cada registro no se incluye aquí; se verifica en la app o con el informe.

## Compatibilidad
- Versiones futuras agregarán campos sin quitar ni renombrar los existentes; un cambio incompatible usará `a3des-cartiya-v2`.
- Un importador debe ignorar los campos que no conozca.
- El esquema exacto de importación de CartiYA! no estaba disponible al diseñar este formato; si CartiYA! requiere otra estructura (por ejemplo CSV de puntos o DXF), se agrega una conversión desde este JSON sin cambiar el formato base.

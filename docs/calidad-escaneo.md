# Control de calidad del escaneo 3D (v0.7)

El escaneo guiado (`ArScanActivity`) toma fotos solo cuando el teléfono se ha desplazado ≥ 12 cm o girado ≥ 10° desde la última foto aceptada. Desde la versión 0.7 cada candidata pasa además por un control de calidad **antes** de guardarse, de modo que el paquete sellado contiene solo fotos útiles para la reconstrucción.

## Métricas (sobre el plano de luminancia Y de la cámara)
Se evalúa el 80 % central de la imagen en una grilla de ~320 columnas (sin convertir a JPEG, unos pocos milisegundos):

| Métrica | Cálculo | Rechazo |
|---|---|---|
| Nitidez | Varianza del Laplaciano de 4 vecinos a resolución completa | `< máx(8; 0,45 × mediana de las últimas 20 candidatas)`; sobre 1000 se acepta siempre |
| Luminancia | Media 0–255 | `< 40` (oscura) o `> 225` (sobreexpuesta) |
| Saturados | Fracción de píxeles ≥ 250 | `> 30 %` |
| Negros | Fracción de píxeles ≤ 12 | `> 45 %` |
| Velocidad | Pose ARCore, suavizada | `> 0,7 m/s` o `> 70 °/s`: no se toma la foto |

El umbral de nitidez es **relativo**: una pared lisa y una alfombra con dibujo tienen nitideces muy distintas, por eso se compara cada foto con las recientes de la misma escena. El mínimo absoluto evita aceptar series completas de fotos movidas.

## Guía en pantalla
- **Anillo de cobertura**: 12 sectores de 30° según hacia dónde mira la cámara, relativos a la primera foto (arriba = dirección inicial). Gris = sin fotos; ocre = 1–3; brasa = 4 o más. El porcentaje cuenta sectores con al menos 2 fotos.
- **Barras de inclinación**: *cen* (cenital, mirando hacia abajo más de 50°), *obl* (oblicua, 15–50°) y *hor* (horizontal o hacia arriba).
- **Mensajes**: motivo de cada descarte, motivo del seguimiento perdido (poca luz, movimiento excesivo, superficie sin textura), y qué falta: vistas cenitales, direcciones sin cubrir o vistas horizontales.
- Cronómetro de tiempo activo (no cuenta pausas ni seguimiento perdido) y contador de descartes.

## Límites
| Límite | Valor |
|---|---|
| Fotos por escaneo | 500 |
| Tiempo activo | 25 min |
| Espacio libre mínimo | 400 MB |
| Memoria libre mínima de la app | 48 MB |
| Puntos ARCore | 300 000 |

Al alcanzar un límite el escaneo se pausa y pide **Terminar y sellar**. Si se toca *Seguir*, se vuelve a comprobar el límite.

## Datos guardados (compatibles con versiones anteriores)
Cada foto en `scan.json → frames[]` agrega:
```json
"q": {"sharp": 412.3, "luma": 118.6, "clip_hi": 0.012, "clip_lo": 0.004}
```
y `scan.json` agrega el resumen:
```json
"quality": {
  "criteria": {"sharpness": "...", "exposure": "...", "speed": "..."},
  "accepted": 132,
  "rejected": {"blur": 9, "dark": 2, "bright": 0, "fast": 5},
  "coverage": {"percent": 83, "azimuth_30deg": [..12..], "pitch_down_oblique_level": [30, 60, 42]},
  "active_s": 412,
  "limit": null
}
```
El mismo resumen queda en la ficha de la captura (`calidad`), se muestra en **Registro** y en el **informe PDF**, y la estación lo copia a `informe.json → escaneo.calidad`. Los paquetes anteriores (sin estos campos) se siguen procesando igual.

Las fotos descartadas **no se guardan**: no forman parte de la evidencia, y el número y motivo de los descartes queda declarado en el resumen.

## Vista previa en el teléfono
Al sellar, los puntos de ARCore se colorean con hasta 80 fotos (la más nítida de cada tramo del recorrido). El color es un promedio ponderado: pesan más las vistas frontales, cercanas y nítidas, lo que reduce el ruido de color respecto de la versión anterior (una sola vista). El tamaño de cada punto se ajusta a la distancia desde la que se vio (≈ 6 píxeles de la imagen original, entre 6 mm y 35 mm).

## Recomendaciones de terreno
- Moverse despacio, detenerse un instante en cada evidencia.
- Iluminar zonas oscuras con linterna difusa; evitar reflejos en vidrios, charcos y pisos encerados.
- Completar el anillo y las tres barras de inclinación antes de sellar.

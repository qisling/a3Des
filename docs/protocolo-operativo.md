# a3Des · Protocolo operativo para el sitio del suceso

Propuesta de procedimiento de uso de a3Des en terreno, para revisión y adaptación por la jefatura y el laboratorio. Complementa —no reemplaza— la normativa institucional, el acta de fijación y la cadena de custodia física. Ante cualquier diferencia, prima el procedimiento institucional.

---

## 1. Principios

1. **Primero preservar, después documentar.** El uso de la app nunca justifica alterar, mover o contaminar el sitio. Las marcas y testigos métricos se colocan según el procedimiento habitual.
2. **El original es el archivo capturado.** Todo lo demás (informe, modelo 3D, mediciones, vistas del visor) es derivado y debe poder rastrearse hasta los originales por su huella SHA-256.
3. **Un caso, un registro.** Crear o seleccionar el caso antes de la primera captura, para que todo quede asociado y en la bitácora.
4. **Redundancia.** a3Des no reemplaza la cámara institucional, la huincha ni el croquis planimétrico cuando estos sean exigidos. Las mediciones críticas se confirman con instrumento físico.
5. **Las reconstrucciones son hipótesis.** Trayectorias, vistas de testigo y modelos 3D se presentan como apoyo a la interpretación, indicando su incertidumbre.

## 2. Antes de salir (preparación del equipo)

- [ ] Teléfono cargado (escaneo y AR consumen batería: llevar batería externa).
- [ ] Espacio libre ≥ 2 GB (cada escaneo ocupa entre 100 y 500 MB).
- [ ] a3Des en la última versión institucionalmente aprobada.
- [ ] Bloqueo con huella/PIN activo e *Impedir capturas de pantalla* activo.
- [ ] Clave pública del equipo exportada y entregada al laboratorio (una vez por equipo).
- [ ] Fecha y hora automáticas del teléfono activadas (la hora de cada captura viene del reloj del equipo).
- [ ] GPS activado.
- [ ] Testigos métricos, numeradores de evidencia y una hoja carta o testigo rectangular para rectificar planos.

## 3. Llegada al sitio

1. Crear el caso (**Caso › Nuevo caso**) con RUC, parte, dirección, hora de llegada, clima e iluminación y perito a cargo.
2. Verificar que el encabezado muestre el caso correcto.
3. Fijación general **antes** de ingresar al sitio: plano General, sin N° de evidencia, desde los accesos y en sentido horario.

## 4. Fijación fotográfica por evidencia

Para cada evidencia numerada, en este orden:

| Paso | Plano en la app | Contenido |
|---|---|---|
| 1 | Medio | La evidencia con su numerador y referencias del entorno. |
| 2 | Primer plano | La evidencia ocupando la mayor parte del cuadro. |
| 3 | Detalle con testigo métrico | Perpendicular, con testigo métrico junto a la evidencia (permite medir después). |

- Escribir el N° de evidencia en la app **antes** de cada captura.
- La tarjeta *Protocolo de fijación* (Caso) y la matriz del informe muestran los planos faltantes: revisarla antes de levantar cualquier evidencia.
- Si una foto sale mal, **no se borra**: se toma otra. Todas las capturas quedan en la bitácora.

## 5. Medición y escaneo

1. **Medición AR** para distancias de referencia rápidas (evidencia–muro, evidencia–evidencia). Registrar también con huincha las medidas que se informarán como definitivas.
2. **Escaneo 3D** cuando el sitio lo justifique (homicidios, sitios complejos, escenas que no se podrán conservar):
   - Escanear **antes** del levantamiento de evidencias y, si es útil, otra vez después.
   - Un recorrido continuo y lento; rodear cada evidencia a dos alturas; incluir vistas cenitales.
   - Dejar un testigo métrico visible: permite comprobar la escala del modelo.
   - Al terminar, **Terminar y sellar** y **Guardar en Descargas**.
3. Anotar en el acta el nombre del ZIP del escaneo y el inicio de su huella SHA-256 (visible en Registro).

## 6. Cierre en el sitio

- [ ] **Registro › Verificar** en las capturas principales (deben decir *Íntegro* y *Firmada*).
- [ ] **Caso › Verificar bitácora** (debe decir *Bitácora íntegra*).
- [ ] Anotar en el acta la cantidad de capturas y el identificador de la bitácora (inicio de la huella final, también en la portada del informe).

## 7. Traspaso y respaldo (cadena de custodia digital)

1. Copiar al medio institucional (computador de la unidad o medio de respaldo autorizado):
   - los originales (fotos, videos, ZIP de escaneo) desde *Descargas/a3Des* o con *Guardar en Descargas*;
   - el `.firma.json` de cada archivo (*Exportar firma*);
   - el **registro CSV** y la **exportación JSON** del caso;
   - la clave pública del equipo.
2. En el equipo receptor, verificar los archivos: `python verificar_firma.py ARCHIVO --clave clave_publica.pem` y, para escaneos, la estación (verifica el manifiesto completo).
3. Registrar el traspaso en el formulario de cadena de custodia: quién entrega, quién recibe, fecha, hora, medio y huellas.
4. **No** enviar evidencia por servicios de mensajería, correo personal ni nubes no autorizadas. *Compartir* de la app es solo para canales institucionales autorizados.

## 8. Procesamiento en la estación

1. Ejecutar la estación sobre una **copia** del ZIP; el original permanece intacto.
2. Si la estación informa *paquete no íntegro*, detener el procesamiento y registrar la novedad.
3. Conservar `informe_reconstruccion.json` junto al modelo: liga el modelo con las huellas del escaneo.
4. Calibrar o comprobar la escala en el visor con un testigo métrico conocido antes de medir.

## 9. Informe

1. Generar el informe PDF desde el caso y revisar el **sello de la portada** (verde = todo verificado).
2. Si el sello es rojo, el informe identifica el archivo o registro afectado: explicar la causa en el informe; nunca reemplazar el original.
3. Indicar en las conclusiones que las mediciones 3D y trayectorias tienen la incertidumbre señalada en el informe.
4. Firmar y timbrar según formato institucional; adjuntar o referenciar la exportación JSON.

## 10. Conservación y baja del equipo

- No desinstalar la app ni borrar sus datos mientras haya casos sin respaldar: las fichas cifradas y la clave de firma se pierden.
- Antes de reasignar o dar de baja un teléfono: respaldar todos los casos (§7), exportar la clave pública y luego restablecer el equipo.
- Pérdida o robo del teléfono: informar de inmediato; la clave pública de ese equipo debe marcarse como no confiable para firmas posteriores a la fecha de la pérdida.

## 11. Limitaciones conocidas (v0.11)

- Probado en simulación y en pruebas automáticas; **pendiente la validación en terreno** con el Huawei P30 Pro (bloqueo biométrico, firma en el Keystore de Huawei, umbrales de calidad del escaneo, rendimiento del informe con muchas fotos).
- La precisión de la medición AR y del escaneo no se ha contrastado formalmente con instrumentos calibrados: hasta hacerlo, usarlas como apoyo y no como medida única.
- La hora de las capturas depende del reloj del teléfono (no hay sello de tiempo de un tercero).
- El estado del visor 3D (marcas, trayectorias) se guarda en el teléfono sin cifrar y no está ligado al caso; las vistas capturadas sí quedan selladas.

# Firma digital del equipo (a3Des 0.6)

Desde la versión 0.6, cada captura y cada registro de la bitácora quedan **firmados digitalmente** por el teléfono. La huella SHA-256 prueba que un archivo no cambió; la firma prueba además **qué equipo lo registró** y que la ficha (fecha, hora, GPS, plano, N° de evidencia) no fue alterada después.

## Esquema `a3Des-firma-v1`

| Elemento | Valor |
|---|---|
| Algoritmo | ECDSA sobre la curva P-256 (secp256r1) con SHA-256 |
| Clave privada | Generada dentro del Android Keystore; StrongBox si el teléfono lo tiene, si no el entorno seguro (TEE). No se puede extraer. |
| Atestación | Al crear la clave se pide un certificado de atestación de Android, que acredita que la clave vive en hardware seguro. Se incluye en la ficha de la clave exportada. |
| ID de la clave | SHA-256 de la clave pública en formato SubjectPublicKeyInfo (DER), en hexadecimal |
| Formato de firma | DER (ASN.1) codificado en Base64 |
| Uso | La app firma sin pedir huella en cada captura; el acceso a la app ya está protegido por el bloqueo con huella/PIN. |

### Qué se firma

**Captura (foto, video, medición AR, escaneo 3D).** Al terminar la captura, la app arma la ficha en JSON (nombre, huella SHA-256 del archivo, tamaño, fecha y hora, GPS, equipo, versión, caso, plano, evidencia, medidas). Se firman **los bytes UTF-8 exactos de ese texto** y la ficha recibe un campo `firma`:

```json
"firma": {
  "esquema": "a3Des-firma-v1",
  "alg": "ECDSA-P256-SHA256",
  "clave": "<ID de la clave>",
  "pub": "<clave pública DER en Base64>",
  "firmadoEn": "2026-12-18T02:00:00-03:00",
  "msg": "<texto JSON exacto de la ficha firmada>",
  "sig": "<firma DER en Base64>"
}
```

Guardar el texto firmado en `msg` evita depender de una "forma canónica" del JSON: quien verifica comprueba la firma sobre `msg` tal cual, y después que el `sha256` dentro de `msg` sea la huella del archivo.

**Registro de bitácora.** Cada registro ya tenía una huella encadenada (`hash`) que cubre su contenido y el registro anterior. Se firma el texto:

```
a3Des-bitacora-v1\n<caseId>\n<i>\n<hash>
```

y el registro guarda `"firma": {"clave": "<ID>", "sig": "<Base64>"}`. La huella encadenada no cambia (no incluye el campo `firma`), así que las bitácoras anteriores siguen verificándose igual.

## Compatibilidad

- Las capturas y registros hechos con versiones anteriores a la 0.6 **no se firman de forma retroactiva**: firmar hoy algo capturado ayer daría una fecha engañosa. Aparecen como *sin firma (anteriores a la v0.6)*; su huella SHA-256 y la cadena de la bitácora siguen verificándose como antes.
- Los archivos originales (JPG, MP4, ZIP) no se modifican: la firma va en la ficha, no en el archivo.
- Si el Keystore del teléfono no permite crear la clave, la app sigue funcionando sin firma y lo indica en *Caso › Seguridad del equipo* y en el informe.

## Verificar en la app

- **Registro › Verificar:** recalcula la huella del archivo y verifica la firma de su ficha.
- **Caso › Bitácora › Verificar:** comprueba la cadena de huellas y la firma de cada registro.
- **Informe PDF:** columna de firma por captura, resumen de firmas de capturas y bitácora, y el *Anexo 7* con el ID y la clave pública del equipo.

## Verificar fuera de la app (por un tercero)

1. En el teléfono: *Caso › Seguridad del equipo › Exportar clave pública*. Se guardan en `Descargas/a3Des/` el archivo `a3des_clave_publica_XXXX.pem` y su ficha `.json` (con la cadena de atestación). Entrega la clave por un canal distinto al de la evidencia (por ejemplo, impresa en el acta) y registra su ID.
2. Para cada archivo: *Registro › Exportar firma* guarda `ARCHIVO.firma.json` en `Descargas/a3Des/`. Para los escaneos, *Guardar en Descargas* copia el ZIP.
3. En el PC, con Python 3 y `pip install cryptography`:

```
python estacion/verificar_firma.py a3des_20261218_020000.jpg --clave a3des_clave_publica_XXXX.pem
```

Resultado `VÁLIDO` significa: la firma corresponde a esa clave, la ficha no fue alterada y la huella del archivo coincide. El programa devuelve código 0 si todo es válido y 1 si algo falla (útil para automatizar).

La estación de reconstrucción (`a3des_estacion.py`) verifica automáticamente `PAQUETE.zip.firma.json` si está junto al ZIP, y deja el resultado en `informe_reconstruccion.json` (opción `--clave` para fijar la clave esperada).

## Límites y riesgos

- La firma acredita el equipo, no a la persona: quien tenga el teléfono desbloqueado y la app abierta puede capturar. Por eso conviene activar el bloqueo con huella/PIN.
- La hora la pone el reloj del teléfono. La firma impide cambiarla después, pero no corrige un reloj mal puesto.
- Si se borran los datos de la app o se cambia de teléfono, se crea una clave nueva: las firmas antiguas siguen verificándose con la clave pública exportada antes. **Exporta la clave pública de cada equipo y guárdala.**
- La firma no prueba que la escena no fue alterada antes de la captura.

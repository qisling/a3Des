# Seguridad del equipo en a3Des (v0.5)

Este documento describe cómo a3Des protege la información guardada en el teléfono. Está escrito para el perito, para el encargado de soporte y para quien deba explicar el sistema ante un tribunal.

## 1. Qué se protege y qué no

| Dato | Dónde vive | Protección |
|---|---|---|
| Fotos, videos, mediciones AR y paquetes de escaneo (`.jpg`, `.mp4`, `.zip`) | Almacenamiento interno de la app | **No se cifran**. Son la evidencia original: su huella SHA-256 debe poder recalcularse byte a byte, en el teléfono o en cualquier PC. Solo la app puede leerlos (sandbox de Android). |
| Ficha de cada captura (`.json`: huella, fecha, GPS, equipo, caso, plano, N° de evidencia) | Almacenamiento interno | Cifrada con AES-256-GCM. |
| Casos (`cases.json`) | Almacenamiento interno | Cifrado con AES-256-GCM. |
| Bitácora de cada caso (`log_<caso>.jsonl`) | Almacenamiento interno | Cada línea cifrada por separado con AES-256-GCM. La cadena SHA-256 se calcula sobre el texto en claro, así que el cifrado no altera la verificación. |
| Estado del visor 3D (evidencias y medidas dibujadas en la escena) | Almacenamiento web interno de la app | Sin cifrar todavía (pendiente). Protegido por el sandbox y por el bloqueo de la app. |

## 2. Cifrado en reposo
- Algoritmo: AES-256 en modo GCM (cifrado autenticado: si alguien modifica un solo byte, el descifrado falla y la bitácora lo marca como dañada).
- Clave: se genera dentro del **Android Keystore** del teléfono (en StrongBox si el equipo lo tiene; si no, en el entorno seguro TEE). La clave no se puede extraer ni copiar.
- IV aleatorio de 12 bytes por cada escritura.
- Formatos:
  - archivo completo: `A3E1` + IV (12 bytes) + texto cifrado con etiqueta GCM de 16 bytes;
  - línea de bitácora: `A3E1:` + Base64(IV + texto cifrado).
- **Migración:** al abrir la versión 0.5, los datos guardados por versiones anteriores (texto plano) se cifran automáticamente antes de mostrar la interfaz. El proceso es idempotente y, si un archivo no se puede leer, se deja intacto. La app sigue leyendo archivos en texto plano.
- Si el Keystore falla, la app guarda en texto plano antes que perder datos, y la tarjeta *Seguridad del equipo* lo informa.

**Consecuencia importante:** como la clave está atada al teléfono, los metadatos cifrados no se pueden leer en otro equipo ni después de borrar los datos de la app. Por eso los respaldos de Android están desactivados (`allowBackup=false`) y la vía de traslado de la evidencia es la exportación (informe PDF, CSV, archivos originales y paquetes de escaneo sellados), que sale en claro y verificable.

## 3. Bloqueo de la app
- Se activa en **Caso › Seguridad del equipo**. Activarlo o desactivarlo exige verificar la identidad.
- Usa la huella o el rostro registrados en el teléfono, o su PIN/patrón (androidx.biometric; en Android 7–8 se usa la pantalla de PIN del sistema).
- Se pide al abrir la app y al volver después del tiempo elegido (inmediato, 1, 5 o 15 minutos). Al volver de la cámara, la medición AR, el escaneo, compartir o imprimir no se pide, salvo que hayan pasado más de 10 minutos.
- Mientras está bloqueada, la interfaz queda oculta detrás de la pantalla de bloqueo.
- Si el teléfono no tiene PIN ni huella configurados, el bloqueo no puede funcionar: la app avisa y deja entrar (para no impedir el acceso a evidencia).

## 4. Privacidad de pantalla
- Opción **Impedir capturas de pantalla** (`FLAG_SECURE`): bloquea capturas, grabación de pantalla y la miniatura en *Recientes*, también en la medición AR y el escaneo.
- La **depuración remota por USB** del visor web queda apagada por defecto (antes estaba siempre encendida y permitía leer la interfaz desde un PC conectado por cable).

## 5. Registro en la bitácora
Cada cambio de configuración de seguridad y la migración a cifrado quedan registrados en la bitácora del caso activo. El informe PDF incluye una fila *Protección del equipo* con el estado al momento de generarlo.

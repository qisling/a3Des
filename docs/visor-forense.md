# Visor forense 3D (v0.8)

El visor (pestaña **Escena 3D**) abre escaneos de a3Des, mallas (.glb, .obj, .ply) y Gaussian splats (.spz, .ply, .splat, .ksplat). Todas las herramientas funcionan igual sobre mallas y sobre splats: el punto tocado se obtiene intersectando el rayo con la superficie del modelo.

## Herramientas

| Herramienta | Uso | Qué guarda |
|---|---|---|
| Recorrer | Girar, acercar y desplazar el modelo. | — |
| Caminar | Joystick para avanzar, arrastrar para mirar; giroscopio y VR con visor de celular. | — |
| Evidencia | Toca la superficie y completa N°, tipo y descripción. | Posición X·Y·Z |
| Medir | Dos toques. Muestra la distancia, su componente horizontal y el desnivel. | Extremos |
| Trayectoria | Toca el origen y luego el impacto. Se pide la **incertidumbre angular** (±°). | Extremos, incertidumbre, descripción |
| Testigo | Toca el piso donde estaba la persona: la cámara se ubica a la altura de sus ojos. Queda guardado como T1, T2… | Posición, altura de ojos, descripción |
| Nota | Toca un punto y escribe una observación. | Texto y posición |
| Escala | Dos toques sobre una medida conocida (huincha, testigo métrico) para calibrar. | Factor de escala |

## Trayectoria e incertidumbre

- Elevación: ángulo sobre la horizontal, positivo hacia arriba en el sentido origen → impacto.
- Azimut: ángulo en el plano horizontal, medido desde el eje −Z del modelo en sentido horario. **No es el norte geográfico** salvo que el modelo se haya orientado al norte.
- El cono parte en el impacto y se abre hacia el origen con el semiángulo indicado. El radio en el origen es `largo × tan(incertidumbre)`. Use el error del método empleado (varilla y transportador, láser, elipse del impacto); si no se conoce, deje el valor por defecto (5°) y dígalo en el informe.

## Capturar vista

El botón **Capturar vista** (sobre el visor y en el panel) guarda una imagen PNG de lo que se ve, con una franja inferior que indica versión, fecha y hora, caso, modelo, tipo de vista (Recorrer, Caminar o Testigo T*n*) y escala. En la app Android la imagen se sella como cualquier captura:

- archivo original en el almacenamiento privado, sin cifrar (su huella no cambia);
- ficha `.json` cifrada con `kind: "visor"`, huella SHA-256, fecha, equipo, caso y un objeto `visor` con el modelo, la vista, la posición de la cámara y del objetivo, el campo visual y la cantidad de marcas;
- firma ECDSA de la ficha (ver [firma-digital.md](firma-digital.md));
- registro en la bitácora del caso: *Captura del visor 3D*.

Las capturas aparecen en **Registro** (insignia *Vista del visor 3D*; no se ofrecen para medir, porque son renders) y en el informe (secciones 4 y 5). En el navegador la imagen solo se descarga y no queda sellada.

## Datos de la escena

Las marcas se guardan por modelo en el almacenamiento del visor (`revive3d:<escena>`), ahora con dos listas nuevas: `notes` (`{id, txt, p}`) y `wit` (`{id, n, p, eye, desc}`). Las trayectorias agregan `inc` (grados) y `desc`. Las escenas guardadas con versiones anteriores se abren sin cambios: las trayectorias antiguas no tienen incertidumbre hasta que se editan.

**Pendiente conocido:** este almacenamiento del visor aún no está cifrado. Las capturas selladas y el informe sí quedan protegidos.

## Realidad virtual

- Visor de celular (Cardboard): en Caminar › *VR con visor de celular*. La separación de ojos usa la escala calibrada.
- Casco WebXR (visor web): el modelo y sus marcas se escalan a metros reales durante la sesión, el joystick izquierdo camina a 1,4 m/s reales y el derecho gira en pasos de 30°. Al salir, el visor vuelve a la escala del modelo.

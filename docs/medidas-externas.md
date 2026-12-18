# Medidas de control con instrumento externo (v0.12)

Si cuentas con un medidor láser (por ejemplo un **Leica DISTO**), sus medidas sirven como **patrón** para verificar y, si quieres, calibrar la escala del modelo 3D. Es opcional: a3Des funciona igual sin ellas.

## Por qué sirve
Un fiscal o un perito de la defensa puede preguntar "¿qué tan exacto es este modelo?". Con medidas de control tomadas en el sitio con un instrumento calibrado, la respuesta queda en el informe con números: error medio, RMS y máximo, en centímetros y en porcentaje.

## En el sitio
1. Toma entre **3 y 6 medidas** con el instrumento, en **distintas direcciones** (largo, ancho y alto) y entre puntos fáciles de reconocer en el modelo: aristas de puertas, esquinas de muebles, marcos de ventanas.
2. Anota a qué corresponde cada una (o deja que el instrumento las guarde en su memoria).

## En a3Des (Escena 3D › Control con instrumento externo)
- **Agregar medida:** descripción, valor en metros, instrumento, N° de serie, fecha y hora. Después toca los dos extremos en el modelo.
- **Importar CSV:** el archivo exportado por la app del medidor (por ejemplo Leica DISTO Plan) o una planilla propia. a3Des detecta el separador (`;` `,` o tabulación), la coma decimal, la columna de medidas y la unidad (m, cm, mm, pies, pulgadas). Antes de importar muestra lo que encontró para confirmar.
- **Vincular:** cada medida importada se vincula al modelo tocando sus dos extremos. La línea verde muestra la diferencia.
- **Calibrar escala con controles:** propone un factor de escala (la mediana de los controles vinculados) y lo aplica si confirmas. Con un solo control no queda margen para verificar: usa 3 o más.

Todo queda en la **bitácora** (ingreso, importación, vinculación con la diferencia y calibración) y en el **informe** (sección de reconstrucción 3D, tabla de control de precisión). En el JSON exportado aparece en `escena3d.controles` y `escena3d.precision`.

## Buenas prácticas
- Si calibras con algunos controles, deja **al menos uno sin usar** para comprobar el resultado.
- Una diferencia grande en un solo control suele ser un punto mal tocado en el modelo: usa **Revincular** antes de concluir que el modelo está mal.
- La conexión directa por Bluetooth con el medidor no está incluida: Leica la limita a socios con su kit de desarrollo. La importación por CSV funciona con cualquier marca.

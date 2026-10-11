# Comparación de modelos de embeddings (Spike 04 §10.7.5 · Vía A)

> Reporte generado durante el spike el 2026-10-10 (harness no versionado).

## Cómo se midió

- **Corpus:** `rag-benchmark-corpus.json` (estado `DRAFT_PENDING_CATEDRA`, sintético): 16 fragmentos, 40 consultas (30 con respuesta esperada).
- **Modelo:** `multilingual-e5-small` (384 dims, ONNX local int8, ADR-023), embeddings in-process.
- **Método:** Vía A del §10.7.5 (sin tocar `rag_chunks`, sin migración): los fragmentos se embeben como vienen, se rankea in-memory por coseno (`top_k = 8`) y se calculan `recall@K` y `MRR`.
- **Latencia:** por consulta, medida alrededor de la llamada de embeddings in-process (no incluye ANN ni generación; no es un benchmark del pod).

## Resultado

| Modelo | recall@1 | recall@3 | recall@5 | MRR | Lat. P50 | Lat. P95 |
|---|---:|---:|---:|---:|---:|---:|
| `multilingual-e5-small` | 96,7 % | 100,0 % | 100,0 % | 0.983 | 3 ms | 4 ms |

> Números **relativos** sobre corpus sintético (`DRAFT_PENDING_CATEDRA`); la comparación definitiva se hace con el corpus de cátedra (`#4000`, §10.7.3).

## Detalle por caso (respuesta esperada)

`rank 1` = el fragmento esperado quedó primero; `sim` es la similitud coseno del fragmento esperado. En este corpus sintético las consultas casi parafrasean los fragmentos, por eso el baseline queda en 100 % (números **relativos**, §10.7.3).

| Consulta | Esperado | Página | rank | sim |
|---|---|---:|---:|---:|
| Que es una funcion recursiva y para que sirve el caso base? | pdf-recursion | 1 | 1 | 0.918 |
| Por que una recursion sin caso base desborda la pila? | pdf-recursion | 2 | 1 | 0.919 |
| Que caracteriza a la recursion de cola? | pdf-recursion | 3 | 1 | 0.886 |
| Como se define Fibonacci de forma recursiva? | pdf-recursion | 4 | 1 | 0.888 |
| Cuando conviene usar recursion para recorrer arboles? | pdf-recursion | 5 | 1 | 0.869 |
| Que guarda un puntero en memoria? | pdf-punteros | 1 | 1 | 0.886 |
| Como avanza la aritmetica de punteros? | pdf-punteros | 2 | 1 | 0.890 |
| Que pasa si desreferencio un puntero nulo? | pdf-punteros | 3 | 1 | 0.880 |
| Como se logra el paso por referencia en C? | pdf-punteros | 4 | 1 | 0.914 |
| Que describe la notacion O grande? | pdf-complejidad | 1 | 1 | 0.899 |
| Cual es la complejidad de la busqueda binaria? | pdf-complejidad | 2 | 1 | 0.908 |
| Que complejidad tiene merge sort en el peor caso? | pdf-complejidad | 3 | 1 | 0.891 |
| Por que un algoritmo O(n^2) no escala? | pdf-complejidad | 4 | 1 | 0.890 |
| Que diferencia hay entre memoria estatica y dinamica? | pdf-memoria | 1 | 2 | 0.856 |
| Con que funciones se reserva y libera memoria dinamica? | pdf-memoria | 2 | 1 | 0.893 |
| Cuando se produce una fuga de memoria? | pdf-memoria | 3 | 1 | 0.908 |
| Explica el caso base en una funcion recursiva | recursion.pdf | — | 1 | 0.901 |
| Que es el stack overflow en recursion | recursion.pdf | — | 1 | 0.874 |
| Definicion de recursion de cola | recursion.pdf | — | 1 | 0.897 |
| Memoizacion aplicada a Fibonacci | recursion.pdf | — | 1 | 0.874 |
| Recorrido recursivo de arboles | recursion.pdf | — | 1 | 0.877 |
| Que es un puntero y como se desreferencia | punteros.pdf | — | 1 | 0.891 |
| Aritmetica de punteros por tipo | punteros.pdf | — | 1 | 0.900 |
| Peligro de un puntero nulo | punteros.pdf | — | 1 | 0.853 |
| Paso por referencia con punteros en C | punteros.pdf | — | 1 | 0.925 |
| Cota superior asintotica de un algoritmo | complejidad.pdf | — | 1 | 0.899 |
| Busqueda binaria y su O(log n) | complejidad.pdf | — | 1 | 0.920 |
| Estabilidad y complejidad de merge sort | complejidad.pdf | — | 1 | 0.894 |
| Por que O(n^2) es inviable a gran escala | complejidad.pdf | — | 1 | 0.905 |
| malloc y free en memoria dinamica | memoria.pdf | — | 1 | 0.915 |

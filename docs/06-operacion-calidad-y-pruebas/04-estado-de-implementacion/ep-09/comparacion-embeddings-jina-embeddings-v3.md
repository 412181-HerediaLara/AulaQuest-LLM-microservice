# Comparación de modelos de embeddings (Spike 04 §10.7.5 · Vía A)

> Reporte generado durante el spike el 2026-10-10 (harness no versionado).

## Cómo se midió

- **Corpus:** `rag-benchmark-corpus.json` (estado `DRAFT_PENDING_CATEDRA`, sintético): 16 fragmentos, 40 consultas (30 con respuesta esperada).
- **Modelo:** `jina-embeddings-v3` (1024 dims, API OpenAI-compatible (https://api.jina.ai/v1)).
- **Método:** Vía A del §10.7.5 (sin tocar `rag_chunks`, sin migración): los fragmentos se embeben como vienen, se rankea in-memory por coseno (`top_k = 8`) y se calculan `recall@K` y `MRR`.
- **Latencia:** por consulta, medida alrededor de la llamada de embeddings (in-process para ONNX; red para cloud; no incluye ANN ni generación).

## Resultado

| Modelo | recall@1 | recall@3 | recall@5 | MRR | Lat. P50 | Lat. P95 |
|---|---:|---:|---:|---:|---:|---:|
| `jina-embeddings-v3` | 96,7 % | 100,0 % | 100,0 % | 0.983 | 326 ms | 449 ms |

> Números **relativos** sobre corpus sintético (`DRAFT_PENDING_CATEDRA`); la comparación definitiva se hace con el corpus de cátedra (`#4000`, §10.7.3).

## Detalle por caso (respuesta esperada)

`rank 1` = el fragmento esperado quedó primero; `sim` es la similitud coseno del fragmento esperado. En este corpus sintético las consultas casi parafrasean los fragmentos, por eso el baseline queda en 100 % (números **relativos**, §10.7.3).

| Consulta | Esperado | Página | rank | sim |
|---|---|---:|---:|---:|
| Que es una funcion recursiva y para que sirve el caso base? | pdf-recursion | 1 | 1 | 0.892 |
| Por que una recursion sin caso base desborda la pila? | pdf-recursion | 2 | 1 | 0.852 |
| Que caracteriza a la recursion de cola? | pdf-recursion | 3 | 1 | 0.896 |
| Como se define Fibonacci de forma recursiva? | pdf-recursion | 4 | 1 | 0.858 |
| Cuando conviene usar recursion para recorrer arboles? | pdf-recursion | 5 | 1 | 0.851 |
| Que guarda un puntero en memoria? | pdf-punteros | 1 | 1 | 0.767 |
| Como avanza la aritmetica de punteros? | pdf-punteros | 2 | 1 | 0.792 |
| Que pasa si desreferencio un puntero nulo? | pdf-punteros | 3 | 1 | 0.847 |
| Como se logra el paso por referencia en C? | pdf-punteros | 4 | 1 | 0.931 |
| Que describe la notacion O grande? | pdf-complejidad | 1 | 1 | 0.827 |
| Cual es la complejidad de la busqueda binaria? | pdf-complejidad | 2 | 1 | 0.826 |
| Que complejidad tiene merge sort en el peor caso? | pdf-complejidad | 3 | 1 | 0.750 |
| Por que un algoritmo O(n^2) no escala? | pdf-complejidad | 4 | 1 | 0.789 |
| Que diferencia hay entre memoria estatica y dinamica? | pdf-memoria | 1 | 2 | 0.712 |
| Con que funciones se reserva y libera memoria dinamica? | pdf-memoria | 2 | 1 | 0.811 |
| Cuando se produce una fuga de memoria? | pdf-memoria | 3 | 1 | 0.913 |
| Explica el caso base en una funcion recursiva | recursion.pdf | — | 1 | 0.897 |
| Que es el stack overflow en recursion | recursion.pdf | — | 1 | 0.727 |
| Definicion de recursion de cola | recursion.pdf | — | 1 | 0.909 |
| Memoizacion aplicada a Fibonacci | recursion.pdf | — | 1 | 0.819 |
| Recorrido recursivo de arboles | recursion.pdf | — | 1 | 0.783 |
| Que es un puntero y como se desreferencia | punteros.pdf | — | 1 | 0.694 |
| Aritmetica de punteros por tipo | punteros.pdf | — | 1 | 0.771 |
| Peligro de un puntero nulo | punteros.pdf | — | 1 | 0.700 |
| Paso por referencia con punteros en C | punteros.pdf | — | 1 | 0.653 |
| Cota superior asintotica de un algoritmo | complejidad.pdf | — | 1 | 0.766 |
| Busqueda binaria y su O(log n) | complejidad.pdf | — | 1 | 0.895 |
| Estabilidad y complejidad de merge sort | complejidad.pdf | — | 1 | 0.810 |
| Por que O(n^2) es inviable a gran escala | complejidad.pdf | — | 1 | 0.780 |
| malloc y free en memoria dinamica | memoria.pdf | — | 1 | 0.899 |

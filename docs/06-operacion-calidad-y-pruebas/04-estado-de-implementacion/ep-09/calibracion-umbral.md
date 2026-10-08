# Calibración del umbral de abstención del RAG (#4005)

> Generado por `RagQualityCalibrationIT` el 2026-10-07. No editar a mano: se regenera con el comando de la clase.

## Cómo se midió

- **Corpus:** `rag-benchmark-corpus.json` de Lara (#4000), estado `DRAFT_PENDING_CATEDRA`: **sintético**, todavía no validado por la cátedra. 4 documentos, 16 fragmentos, 40 consultas (30 con respuesta esperada y 10 que deben abstenerse).
- **Embeddings:** `multilingual-e5-base` (ONNX local int8, ADR-023), los mismos que usaría producción. Con el proveedor `fake` la tabla no tendría sentido.
- **Runner:** `RagBenchmarkService` de Lara (#4002) con `top_k = 8` y `min_chunks = 1` (los de V56); solo varía `min_score`.
- **Respuestas sin respaldo:** consultas que debían abstenerse y se respondieron.
- **Abstenciones de más:** consultas con respuesta esperada en las que se abstuvo.

## Tabla

| Umbral (`min_score`) | recall@3 | Respuestas sin respaldo | Abstenciones correctas | Abstenciones de más |
|---:|---:|---:|---:|---:|
| 0.70 | 100,0 % | 10 / 10 | 0 / 10 | 0 / 30 |
| 0.71 | 100,0 % | 10 / 10 | 0 / 10 | 0 / 30 |
| 0.72 | 100,0 % | 10 / 10 | 0 / 10 | 0 / 30 |
| 0.73 | 100,0 % | 10 / 10 | 0 / 10 | 0 / 30 |
| 0.74 | 100,0 % | 10 / 10 | 0 / 10 | 0 / 30 |
| 0.75 | 100,0 % | 9 / 10 | 1 / 10 | 0 / 30 |
| 0.76 | 100,0 % | 8 / 10 | 2 / 10 | 0 / 30 |
| 0.77 | 100,0 % | 8 / 10 | 2 / 10 | 0 / 30 |
| 0.78 | 100,0 % | 7 / 10 | 3 / 10 | 0 / 30 |
| 0.79 | 100,0 % | 5 / 10 | 5 / 10 | 0 / 30 |
| 0.80 | 100,0 % | 5 / 10 | 5 / 10 | 0 / 30 |
| 0.81 | 100,0 % | 1 / 10 | 9 / 10 | 0 / 30 |
| 0.82 **←** | 100,0 % | 0 / 10 | 10 / 10 | 0 / 30 |
| 0.83 | 100,0 % | 0 / 10 | 10 / 10 | 0 / 30 |
| 0.84 | 96,7 % | 0 / 10 | 10 / 10 | 1 / 30 |
| 0.85 | 90,0 % | 0 / 10 | 10 / 10 | 3 / 30 |
| 0.86 | 73,3 % ✗ | 0 / 10 | 10 / 10 | 8 / 30 |
| 0.87 | 63,3 % ✗ | 0 / 10 | 10 / 10 | 11 / 30 |
| 0.88 | 43,3 % ✗ | 0 / 10 | 10 / 10 | 17 / 30 |
| 0.89 | 26,7 % ✗ | 0 / 10 | 10 / 10 | 22 / 30 |
| 0.90 | 10,0 % ✗ | 0 / 10 | 10 / 10 | 27 / 30 |
| 0.91 | 0,0 % ✗ | 0 / 10 | 10 / 10 | 30 / 30 |
| 0.92 | 0,0 % ✗ | 0 / 10 | 10 / 10 | 30 / 30 |

✗ = no cumple recall@3 ≥ 85 %.

## Propuesta

Proponer **`min_score = 0.82`** (hoy el default de V56 es `-1`, que nunca se abstiene).

- Regla: entre los umbrales con recall@3 ≥ 85 %, el que más abstenciones correctas logra; ante empate, el de mayor recall@3 y después el más bajo.
- Con ese valor: recall@3 100,0 %, 10 de 10 abstenciones correctas, 0 respuestas sin respaldo y 0 abstenciones de más.
- **El default no se cambia en este PR:** requiere el OK del dueño de la HU y, por ser un corpus sintético, conviene repetir la calibración con el corpus de la cátedra antes de fijarlo.
- **Mientras no se apruebe**, el KPI "cita o abstención" del [reporte](reporte-benchmark.md) queda en ✗ (75 %, 30/40): con `-1` las 10 consultas fuera de tema se responden sin respaldo. Aprobación del umbral: pendiente.

# Medición de costo de embeddings por M1 y vista K/MRR (Spike 04 §10.7)

Fecha: 2026-10-13. Épica G03 — RAG y consulta de material. Medición sobre el entorno local
(`compose.yaml` + `compose.debug.yaml`), con la función `embedding` asignada a **Gemini**
(`gemini-embedding-001`) en `function_model_config`.

> Números **reales** del entorno de desarrollo, **no** del pod objetivo ni del corpus de cátedra
> (`#4000`). Completan la columna **Costo USD** del registro del spike `04` §10.7.

## 1. Costo real de embeddings por el AI Gateway (M1)

- **Proveedor activo:** `gemini` · modelo `gemini-embedding-001` · función `embedding` `ENABLED`.
- **Material indexado:** 270 chunks con `embedding_model = gemini:gemini-embedding-001`.
- **Llamadas registradas** (`llm.ai_call_log`, `function_key = EMBEDDING`): **290 llamadas**,
  **728 839 tokens de entrada**, 0 de salida.
- **Precio verificado** (página oficial de Google, 2026-10-13): **USD 0,15 / 1M tokens** de entrada
  (tier pago; USD 0,075 en modo *batch*).

### Desglose por resultado

| Resultado | Llamadas | Tokens de entrada |
|---|---:|---:|
| `OK` | 176 | 56 103 |
| `PROVIDER_ERROR` | 112 | 666 752 |
| `BREAKER_OPEN` | 2 | 5 984 |
| **Total** | **290** | **728 839** |

### Costo

- **Costo registrado por el servicio:** **USD 0,00000000** — y estaba **mal**, no por el modelo.

  **Hallazgo:** `llm.ai_model_price` estaba **vacía**. Sin fila de precio para
  `gemini / gemini-embedding-001`, el cálculo de costo del Gateway daba `0` para cada llamada; el
  servicio subestimaba el gasto a cero.

- **Costo derivado** con el precio verificado (tokens × 0,15 / 1 000 000):
  - sobre **todo** lo enviado (incluye los `PROVIDER_ERROR`): **USD 0,1093**;
  - solo sobre las llamadas `OK`: **USD 0,0084**.
  - Los `PROVIDER_ERROR` pueden o no facturarse según el proveedor; por eso se reportan ambos.

### Verificación: precio cargado y costo registrado (2026-10-13)

Se cargó el precio en `ai_model_price` (`gemini / gemini-embedding-001` → `0,000150` USD/1K de
entrada, `0` de salida; equivale a los **USD 0,15 / 1M** verificados) y se forzó **una** llamada real
re-marcando un fragmento para que el worker de reindexado lo re-vectorizara por M1.

- Worker: `Reindexado RAG [lote=1, actualizados=1]`.
- Llamada nueva: **165 tokens** → **`cost_usd = 0,00002475`** (exactamente `165 × 0,000150 / 1000`).
- Las filas **anteriores** siguen en `0` (el costo se calcula al registrar la llamada, no se recalcula).

**Conclusión:** con la fila de precio, el servicio **sí** registra el costo correcto; el único cambio
necesario fue cargar el precio (dato, no código ni migración).

### Observación de fiabilidad

El **38 %** de las llamadas de embedding terminó en `PROVIDER_ERROR` (112/290), con 666 752 tokens
consumidos en vano. Es una señal a vigilar contra el riesgo de "red/cuota" del ADR-025/ADR-026.

## 2. Vista parametrizable de K/MRR (recall@1/3/5 y MRR)

**Hallazgo de implementación:** `RagBenchmarkService.rankFor` **acota la búsqueda del acierto al
top-3** (`RECALL_K = 3`), así que `rag_benchmark_case_results.rank_found` solo vale `0..3`. El spike
`04` §11 (HU-C/T3) describe la vista K/MRR "desde `rank_found`", pero **`recall@5` y el MRR real no se
pueden derivar de esa columna**. El dato que sí lo permite es
`rag_benchmark_case_results.retrieved_chunk_ids` (lista ordenada de fragmentos recuperados), que ya se
persiste: cruzando ese orden con la expectativa del caso y la metadata del chunk
(`rag_chunks.document_id`/`page_number`) se obtiene el rango real sin migración.

### Consulta de referencia (sin migración)

```sql
WITH answer_cases AS (
  SELECT c.id AS case_id,
         COALESCE(c.expected_document_id, d.id) AS expected_doc_id,
         c.expected_page_number AS expected_page
  FROM llm.rag_benchmark_cases c
  LEFT JOIN llm.rag_documents d
         ON c.expected_document_id IS NULL AND d.file_name = c.expected_document_name
  WHERE c.active AND NOT c.expect_abstention
), case_rank AS (
  SELECT r.run_id, r.case_id,
         MIN(u.ord) FILTER (WHERE ch.document_id = a.expected_doc_id
                              AND (a.expected_page IS NULL OR ch.page_number = a.expected_page)) AS rank
  FROM llm.rag_benchmark_case_results r
  JOIN answer_cases a ON a.case_id = r.case_id
  LEFT JOIN LATERAL unnest(r.retrieved_chunk_ids) WITH ORDINALITY AS u(chunk_id, ord) ON TRUE
  LEFT JOIN llm.rag_chunks ch ON ch.id = u.chunk_id
  GROUP BY r.run_id, r.case_id
)
SELECT run_id,
       round(avg(COALESCE((rank <= 1)::int, 0)), 4) AS recall_at_1,
       round(avg(COALESCE((rank <= 3)::int, 0)), 4) AS recall_at_3,
       round(avg(COALESCE((rank <= 5)::int, 0)), 4) AS recall_at_5,
       round(avg(COALESCE(1.0 / NULLIF(rank, 0), 0)), 4) AS mrr
FROM case_rank
GROUP BY run_id;
```

- La consulta **corre** contra el esquema vigente y, con una corrida persistida, devuelve números
  (ver *Estado*).
- **No altera** los KPIs existentes (`recall@3` se sigue calculando como hoy en `RagQualityMetrics`).
- `recall@K` es parametrizable cambiando el umbral; el **MRR** no depende de K.

### Estado — con datos (2026-10-13)

Corrida persistida: se sembró el corpus sintético (`recursion.pdf`, `punteros.pdf`,
`complejidad.pdf`, `memoria.pdf`; 16 fragmentos) en una cohorte y se corrió el benchmark real por M1
(Gemini) con `run_id = 5176e9ad-3a8a-4788-889b-c49d69af7002` (40 casos: 30 con respuesta, 10 de
abstención). La vista devolvió:

| run | recall@1 | recall@3 | recall@5 | MRR |
|---|---:|---:|---:|---:|
| `5176e9ad-…` | 100,0 % | 100,0 % | 100,0 % | 1.000 |

Coincide con el `recall@3` que reportó la corrida (100 %). **Caveat:** el corpus es **sintético** y
las consultas casi parafrasean los fragmentos, así que el fragmento esperado cae siempre en rank 1;
son valores **relativos** (§10.7.3), válidos como **prueba de método**, no como dictamen de calidad.

## Pendiente

- **Confirmar el precio** cargado (`gemini-embedding-001` en `ai_model_price`) con el dueño del costo
  de IA antes de darlo por permanente; es un `INSERT` en la tabla de datos, no una migración.
- **Recalcular** (o dejar como histórico) las llamadas previas, que quedaron con `cost_usd = 0`.
- Repetir la corrida K/MRR con el **corpus real de cátedra** (`#4000`): los valores sintéticos no
  deciden.

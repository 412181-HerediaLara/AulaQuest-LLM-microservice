# Reporte de calidad de la ingesta

- **Estado:** 🟢 Implementado (HU #3989). Se evalúa por versión de material y se persiste.
- **Contrato:** `QualityReport` en
  [`docs/contracts/llm-service.openapi.yaml`](../../../contracts/llm-service.openapi.yaml)
  (endpoint `GET /api/llm/rag/documents/{id}/quality-report`).
- **Código:** `domain/rag/{IngestionQualityEvaluator,QualityThresholds,QualityReport}`,
  `application/service/RagQualityService`,
  `adapter/out/persistence/RagQualityReportRepository`.

## Qué hace

1. **Evalúa** el texto efectivamente indexado (texto + OCR + tablas + diagramas) de cada página y
   calcula:
   - `pages`, `chars_per_page_avg`, `non_printable_ratio`, `pages_without_text`.
2. **Aplica tres reglas** (`IngestionQualityEvaluator`):
   - `MIN_CHARS_PER_PAGE` — promedio por debajo de `llm.rag.quality.min-chars-per-page` (100).
   - `MAX_NON_PRINTABLE_RATIO` — no imprimibles por encima de
     `llm.rag.quality.max-non-printable-ratio` (0.05).
   - `MAX_PAGES_WITHOUT_CHUNKS_RATIO` — páginas sin texto por encima de
     `llm.rag.quality.max-pages-without-chunks-ratio` (0.10).
3. **Persiste** el reporte en `rag_quality_reports` (una fila por evaluación).
4. **Decide** según `llm.rag.quality.enforce` (por defecto `false`):
   - `false`: el material se indexa igual; el reporte queda con `passed=false` y la cohorte lo
     consulta por el endpoint.
   - `true`: se aborta con `IngestionQualityBelowThresholdException` → **409** con
     `quality_report` y las reglas incumplidas en el mensaje.
5. **OCR truncado (B1):** si se agotó el presupuesto de OCR, el reporte se marca
   `passed=false` con la regla `OCR_BUDGET_EXHAUSTED`, aunque los umbrales numéricos se cumplan:
   el material quedó incompleto.

## Umbrales y configuración

| Propiedad | Default | Uso |
|---|---|---|
| `llm.rag.quality.enforce` | `false` | Rechazar (409) si no pasa |
| `llm.rag.quality.min-chars-per-page` | `100` | Mínimo de caracteres promedio |
| `llm.rag.quality.max-non-printable-ratio` | `0.05` | Máximo de no imprimibles |
| `llm.rag.quality.max-pages-without-chunks-ratio` | `0.10` | Máximo de páginas sin texto |

## Huecos a dejar dicho

- El reporte no persiste el detalle de las reglas ni el flag de OCR truncado; el `passed=false`
  se conserva, pero para saber *por qué* hay que mirar el `QualityReport` en el momento del 409 o
  los logs. Agregarlo requeriría una columna nueva (DDL) y una aprobación aparte.

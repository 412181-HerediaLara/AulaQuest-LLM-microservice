# 02 — Observabilidad

Artefactos de observabilidad del pipeline RAG y del resto de `llm-service`. Las métricas se
instrumentan en código con Micrometer (`RagMetrics`) y se exponen en `/actuator/prometheus`
(`management.server.port`, por defecto `8087`).

## Reglas de alerta (`alertas/`)

| Archivo | Qué es |
|---|---|
| `alertas/rag-alerts.yml` | Reglas Prometheus del pipeline RAG (`RagMaterialIndexingFailed`, `RagMaterialResultMissing`, `RagMaterialResultOutboxDelayed`, `RagHighIngestionFailureRate`, `RagRetrievalHighLatency`, `RagWorkerStalled`, `RagMaterialMetricDetailSaturated`, `RagIngestionObservationUnhealthy`). |
| `alertas/rag-alerts.tests.yml` | Pruebas de esas reglas con `promtool test rules`. Cubren el disparo ante un fallo con un código canónico nuevo (`failure_reason`) y ante un material terminal sin resultado. |

### Cómo validarlas

```bash
./scripts/validate-rag-alerts.sh
```

Usa el `promtool` local si está en el `PATH`; si no, la imagen `prom/prometheus` vía Docker; si no
hay ninguno de los dos, avisa y no falla. El test `RagAlertsPromtoolTest` corre este script cuando
hay `promtool`.

### Cómo cargarlas

El archivo de reglas **no lo carga un Prometheus de este repositorio** (no hay uno). Es una entrega
a la plataforma: en el Prometheus compartido (Tema 11) se agrega a su `rule_files`:

```yaml
rule_files:
  - /etc/prometheus/rules/rag-alerts.yml
```

La alerta `RagMaterialResultMissing` es de **severidad crítica**: un material terminal sin
`MATERIAL_INDEXED` ni `MATERIAL_INDEXING_FAILED` en el outbox rompe la garantía "un resultado por
material" del contrato con Cursos.

## Dashboards (`dashboards/`)

- `dashboards/rag-ingestion-dashboard.json`: panel de Grafana de la ingesta por referencia
  (`failure_reason`, `materialId`, `version`, resultados y observación).

## Métricas de detalle por material

`RagMetrics` expone métricas de detalle `llm.rag.ingestion.material.*` etiquetadas por `materialId`
y `version`, acotadas por instancia (`LLM_RAG_MATERIAL_METRICS_MAX_PAIRS`, TTL
`LLM_RAG_MATERIAL_METRICS_IDLE_TTL`). Se registran de forma perezosa: aparecen tras la primera
operación de un material. Los agregados sin `materialId`/`version` siguen disponibles siempre.

## Monitor de resultados de ingesta (por réplica)

`RagIngestionObservationWorker` corre **en cada réplica** del servicio: su conjunto
`alreadyReportedMissing` y los gauges `llm.rag.ingestion.observation.*` son **locales a cada
instancia**. Con N réplicas, la misma ausencia puede quedar registrada en el log N veces y cada
réplica expone sus propios valores; las alertas `RagMaterialResultMissing`,
`RagMaterialResultOutboxDelayed` y `RagIngestionObservationUnhealthy` se evalúan sobre cada serie y
Prometheus las agrega (`sum`/`max`).

Esa deduplicación de logs entre réplicas **no es un objetivo**: la evidencia dura de "un resultado
por material y versión" vive en `llm.event_outbox`: la fija el índice único parcial
`event_outbox_unique_material_result` (V98) junto al `ON CONFLICT DO NOTHING` del insert (#7611).

## Índice único del outbox (V98)

El índice parcial `event_outbox_unique_material_result` se crea con `CREATE UNIQUE INDEX` **sin**
`CONCURRENTLY` (migración `V98__event_outbox_unique_material_result.sql`): durante la migración
bloquea brevemente los inserts del outbox. Es aceptable por el tamaño actual del outbox; en entornos
con alto volumen de eventos conviene recrearlo con `CONCURRENTLY`, fuera de la transacción de Flyway.

## Idempotencia acotada a la retención del outbox

`purgePublished` borra las filas publicadas pasados los `llm.rag.outbox-retention-days` (30 días por
defecto). Pasado ese plazo, un reproceso del mismo `(material, versión)` **podría volver a publicar**
el resultado: el respaldo del índice único ya no tiene la fila que lo bloqueaba. La ventana de
idempotencia dura es, entonces, la retención del outbox.

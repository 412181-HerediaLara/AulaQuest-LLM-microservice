# Restauración de la idempotencia de publicación de resultados (#7611)

Fecha: 2026-10-13. Épica G03 — RAG y consulta de material (HU 3964, tarea 7611).

## Qué se hizo

Se restauró la guarda de idempotencia por `(event_type, material_id, version)` en
`RagIngestionFailureReporter` para que reprocesar o reintentar el mismo material y versión no
inserte un segundo `MATERIAL_INDEXED` / `MATERIAL_INDEXING_FAILED` en `llm.event_outbox`.

## Causa raíz

La guarda la introdujo `cb826a884` (#7611) y **se perdió en el merge `3ae4731cc`**
(`Merge remote-tracking branch 'origin/develop' into feature/ep09-rag-tareas-lara`), que resolvió
`RagIngestionFailureReporter` tomando la versión de `develop` y descartó la de la rama. No la quitó
`7ec103367` (PR #171): ese commit la recibió ya ausente y reescribió alrededor, dejando un comentario
que afirmaba que la deduplicación existía.

Evidencia (ocurrencias de `alreadyEnqueuedResult` en el archivo): `cb826a884` → 2; `7b6524a90`
(rama, pre-merge) → 2; `d4407a0a5` (`origin/develop`) → 0; `3ae4731cc` (merge) → **0**.

Como efecto colateral, `KafkaEventProducer.alreadyEnqueuedResult` y
`EventOutboxRepository.existsResult` quedaron sin uso y se perdieron los dos tests unitarios y el IT
que cubrían el reproceso.

## Qué se cambió

| Punto | Antes | Ahora |
|---|---|---|
| `RagIngestionFailureReporter.completeAndReport` | sin guarda | guarda por `MATERIAL_INDEXED` + `reportedVersion` |
| `RagIngestionFailureReporter.publish` | sin guarda | guarda por `MATERIAL_INDEXING_FAILED` + `job.version()` |
| Concurrencia (TOCTOU) | dos transacciones idénticas podían pasar ambas | advisory lock transaccional `pg_advisory_xact_lock` por resultado, en la misma transacción |
| Literales SQL en el outbox | `'MATERIAL_INDEXED'`/`'MATERIAL_INDEXING_FAILED'` repetidos | constantes `EventOutboxRepository.MATERIAL_*` |
| Cobertura | sin tests de dedup | 2 unitarios + 2 IT restaurados/nuevos |
| Guía operativa | no mencionaba el comportamiento por réplica | documentado en `docs/05-operacion-y-despliegue/02-observabilidad/README.md` |

Sin migración ni DDL: el invariante duro de base (índice único) queda para una tarea aparte; el
advisory lock cierra el caso concurrente sin tocar el esquema.

## Evidencia

- Guarda: `RagIngestionFailureReporter` (`completeAndReport`, `publish`).
- Lock: `EventOutboxRepository.lockMaterialResult` / `KafkaEventProducer.lockMaterialResult`.
- Tests: `RagIngestionFailureReporterTest` (`reprocessingAnIndexedVersionDoesNotEnqueueASecondMaterialIndexed`,
  `aFailureAlreadyReportedForThatVersionDoesNotEnqueueASecondMaterialIndexingFailed`) y
  `RagMaterialResultEventsIT` (`reprocessingTheSameVersionDoesNotPublishASecondResult`,
  `reprocessingTheSameFailedVersionDoesNotPublishASecondFailure`).

## Pendiente

- Índice único / constraint en `event_outbox` como garantía dura en base (requiere migración Flyway
  y deduplicar filas existentes): tarea aparte, con aprobación explícita.

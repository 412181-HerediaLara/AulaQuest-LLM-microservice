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

## Respaldo en base (aprobado)

El `existsResult` del reporter no tenía respaldo en el esquema: dos transacciones concurrentes podían
insertar el mismo resultado terminal. Con la migración **aprobada por la administración de migraciones**
(2026-10-13) se agregó:

> **Aprobación explícita de la migración V98 (DDL/DML destructivo, AGENTS §3.1):** Lara Heredia,
> **administradora de migraciones**, 2026-10-13. Quedan autorizados el `DELETE` de deduplicación y el
> `CREATE UNIQUE INDEX` tal como están (este PR mergea primero; `#174` renumera su bloque). El archivo
> `V98` no se edita para no cambiar el checksum de Flyway.

- `V98__event_outbox_unique_material_result.sql`: deduplica filas existentes por
  `(event_type, message_key, payload->>'version')` y crea el índice único parcial
  `event_outbox_unique_material_result` para `MATERIAL_INDEXED` / `MATERIAL_INDEXING_FAILED`.
- `EventOutboxRepository.insert` con `ON CONFLICT DO NOTHING`: el duplicado se ignora sin romper la
  transacción.
- IT `EventOutboxMaterialResultUniqueIT`: verifica el rechazo del índice y el `ON CONFLICT`.

Seguimiento en Taiga: tarea **#8324** (US #3964).

## Otros

- Los literales `MATERIAL_INDEXED` / `MATERIAL_INDEXING_FAILED` del SQL se extrajeron a las
  constantes `EventOutboxRepository.MATERIAL_*` y se reusan desde `RagIngestionJobRepository`.

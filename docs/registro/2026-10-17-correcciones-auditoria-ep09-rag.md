# Correcciones de la auditoría EP-09 (dominio RAG)

Fecha: 2026-10-17. Épica EP-09 (RAG). Rama: `fix/ep09-rag-correcciones`.

## Decisión anterior

La auditoría de solo lectura del 16-10-2026 sobre `mk-luisao-01` (`llm-service:v12`)
detectó, entre otros: eventos de `courses.events` rechazados en silencio por falta de
`traceparent` (8 en dead-letter), el contador de cola de ingesta que nunca decrecía,
corridas de benchmark duplicables, sobrefragmentación de tablas PDF, registros con
`page_type` vacío, gauges huérfanos y el nombre del evento de fallo de ingesta
divergente entre el contrato principal y el bilateral.

## Motivo

Cerrar las brechas de **dominio RAG** de esa auditoría (T01, T02, T03, T06, T09 y T10)
sin tocar el server: todo se resuelve en el repositorio (código, migraciones, alertas y
contratos). Las tareas de plataforma, AI Gateway, identidad e integración (T04, T05, T07,
T08, T11, T12) quedan fuera por no ser del dominio RAG.

## Regla vigente

- **T10 · nombre del evento de fallo.** Fuente de verdad: `MATERIAL_INDEXING_FAILED`
  (key `material_id`, payload `{material_id, version, course_cohort_id, failure_reason}`
  con 8 códigos), como ya lo emitía el código y lo fija el contrato bilateral v1.3.0. El
  **AsyncAPI principal** (`llm-service.asyncapi.yaml`, ahora v9.6.0) se alinea; el espejo
  `.skill-hub/` es una publicación del Skill Hub y no se edita.
- **T01 · eventos sin `traceparent`.** El rechazo del envelope se tipa con cardinalidad
  cerrada; el listener cuenta los rechazos por `traceparent` en
  `llm.rag.ingestion.events.rejected{reason}` y dispara la alerta
  `RagCoursesEventsRejectedForTraceparent`. La validación del contrato sigue estricta.
- **T02 · cola de ingesta.** `llm.rag.ingestion.jobs{state}` pasa a **gauge** con los
  conteos reales de `rag_ingestion_jobs` (queued/running/failed), refrescado por el
  monitor de resultados. El contador de transiciones se conserva con nombre propio
  (`llm.rag.ingestion.job.transitions`) porque las alertas de tasa y de worker estancado
  necesitan una señal monótona.
- **T03 · benchmark idempotente.** `POST /admin/rag/benchmark/runs` acepta `Idempotency-Key`
  opcional; con índice único parcial (V154) dos envíos concurrentes con la misma clave
  producen una única corrida. Sin clave, el comportamiento no cambia.
- **T06 · tablas PDF.** La extracción agrupa la continuación de una tabla en la página
  siguiente (mismo encabezado y columnas) y descarta el encabezado repetido, para que un
  cuadro que cruza páginas genere fragmentos proporcionales a su contenido.
- **T09 · `page_type` y gauges.** Una cadena vacía se normaliza a `NULL` al escribir
  (más migración de datos y CHECK en V153); al retirar o reemplazar una versión se
  eliminan sus gauges de detalle.

## Fuentes

- `app/.../adapter/in/web/RagBenchmarkController.java`, `application/service/RagBenchmarkService.java`
- `app/.../messaging/kafka/consumer/{CourseMaterialListener,EnvelopeValidation}.java`
- `app/.../application/service/RagMetrics.java`, `RagVersionActivationService.java`
- `app/.../application/worker/RagIngestionObservationWorker.java`, port `RagIngestionObservationPort`
- `app/.../adapter/out/persistence/{RagIngestionJobRepository,RagBenchmarkRepository,PgVectorStoreAdapter}.java`
- `app/.../infrastructure/rag/PdfBoxTableExtractionAdapter.java`
- `docs/contracts/llm-service.asyncapi.yaml`, `docs/contracts/llm-service.openapi.yaml`
- `docs/05-operacion-y-despliegue/02-observabilidad/alertas/rag-alerts.yml`

## Documentos corregidos

- `docs/contracts/llm-service.asyncapi.yaml` (v9.6.0) y `docs/contracts/informe-contratos-tema-02-cursos.md`.
- `docs/contracts/llm-service.openapi.yaml` (v3.14.0, `Idempotency-Key` del benchmark).
- `docs/05-operacion-y-despliegue/02-observabilidad/alertas/rag-alerts.yml` y `rag-alerts.tests.yml`.
- Este registro y su fila en `docs/registro/README.md`.

## Responsable

Implementación: equipo `llm-service` (Tema 07).

## Evidencia

- Tests verdes y ejecutados: `CourseMaterialListenerTest`, `RagAlertsRulesTest`, `RagMetricsTest`,
  `RagVersionActivationServiceTest`, `RagIngestionObservationWorkerTest`, `RagBenchmarkServiceTest`,
  `RagBenchmarkControllerTest`, `PdfBoxTableExtractionAdapterTest`, `CourseMaterialIngestionAsyncApiContractTest`.
- ITs (Testcontainers) verdes: `RagIngestionJobStatesIT`, `PgVectorStoreAdapterIT`, `RagBenchmarkRepositoryIT`
  (aplican las migraciones V153/V154 y sus garantías).
- Checkstyle verde en `app` (sin tocar reglas ni umbrales).
- **Pendiente (lo corre una persona):** `./mvnw verify` completo del bundle.

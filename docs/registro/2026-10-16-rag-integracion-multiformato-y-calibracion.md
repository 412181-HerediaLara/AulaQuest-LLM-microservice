# RAG multiformato: embeddings reales por defecto y LINK/VIDEO listos tras flag

Fecha: 2026-10-16. Épica EP-09 (RAG). Ramas: `fix/rag-integracion-multiformato-y-calibracion`
(esta) y `feature/rag-support-policy-default` (default calibrado, relacionada).

## Decisión anterior

- El proveedor de embeddings ONNX local (`ADR-023`) estaba **apagado por defecto** en el server:
  sin `LLM_ONNX_LOCAL_ENABLED=true` no había vectorización real y el material no quedaba
  consultable.
- `LINK` y `VIDEO` estaban **implementados en dominio y worker** pero eran **inalcanzables**: el
  listener los mandaba a dead-letter y el contrato v1.3.0 los marca `x-proposed-values`.
- El default calibrado de la política de respaldo (`0.818 / 8 / 2`) se estaba por sembrar en
  `feature/rag-support-policy-default` (`V142`).

## Motivo

Cerrar las brechas de **consulta** (embeddings reales) sin tocar contratos, y dejar el soporte de
`LINK`/`VIDEO` **listo para encender** cuando Cursos confirme la ampliación del contrato, sin
re-diseño y sin cambiar el comportamiento por defecto.

## Regla vigente

- **ONNX en el server:** `compose.server.yaml` enciende `LLM_ONNX_LOCAL_ENABLED` por defecto
  (`:-true`); `application.yml` lo deja en `false` para dev/test (proveedor `fake`). Sin el modelo
  montado en `/models/multilingual-e5-base`, el arranque **falla** con mensaje accionable
  (`OnnxTextEmbedder`); la dimensión se valida en `EmbeddingInvocationService` (`768`). Rollback:
  `LLM_ONNX_LOCAL_ENABLED=false`.
- **LINK/VIDEO:** se agregan los flags `llm.rag.sources.link-enabled` y
  `llm.rag.sources.video-enabled` (default `false`). Con el flag **apagado**, el listener manda el
  evento a dead-letter (idéntico a producción); con el flag **prendido**, valida `url` y encola el
  `Source` con el `SourceType` correcto. **No se modifica el contrato**: `source_type` sigue
  `x-proposed-values: [LINK, VIDEO]`. El worker/dominio ya soportan ambos orígenes.
- **Sin migración en esta rama.** El default calibrado lo aporta `feature/rag-support-policy-default`
  (`V142__rag_support_policy_calibrated_defaults.sql`). Esa migración **debe renumerarse** cuando
  `feature/ep09-rag-sin-ia` (que usa `V142__rag_lexical_index.sql`) mergee primero: el próximo
  libre es **V145** (V143/V144 los usa la rama gateway).

## Fuentes

- `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/messaging/kafka/consumer/CourseMaterialListener.java`
- `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/worker/RagIngestionJobWorker.java`
- `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/EmbeddingInvocationService.java`
- `provider-onnx-local/.../OnnxTextEmbedder.java`
- `compose.server.yaml`, `.env.example`, `app/src/main/resources/application.yml`
- `docs/03-capacidades-de-ia/rag-e-ingesta/06-spec-integracion-multiformato-indexado-embeddings.md`

## Documentos corregidos

- `docs/03-capacidades-de-ia/rag-e-ingesta/06-spec-integracion-multiformato-indexado-embeddings.md`
  (nuevo).
- `compose.server.yaml` (ONNX default `true`), `.env.example` (documentación),
  `application.yml` (flags `llm.rag.sources`).
- Fichas de backlog `tareas/ep-09/{h04,h08,h05}.md` e índice.
- Este registro y su fila en `docs/registro/README.md`.

Documentos **históricos relacionados** (no editados): `ep-09/calibracion-umbral.md`,
`ep-09/reporte-benchmark.md` (autogenerados por `RagQualityCalibrationIT`).

## Responsable

Decisión e implementación: equipo `llm-service` (Tema 07).

## Evidencia

- `CourseMaterialListenerTest` (52 tests, verdes): LINK con flag apagado → dead-letter; LINK/VIDEO
  con flag encendido → encolado con `SourceType` y `url`/`transcript_url`; VIDEO sin `url` →
  dead-letter; `source_type` desconocido → dead-letter.
- Gate de calidad (§2.8 de la spec): pendiente de cerrar con `./mvnw verify` completo antes del PR.
- Re-calibración (T1) y prueba del tutor (T4): pendientes de entorno con ONNX real y despliegue.

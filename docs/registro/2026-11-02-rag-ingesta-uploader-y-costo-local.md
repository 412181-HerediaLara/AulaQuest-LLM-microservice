# RAG — Uploader de la ingesta, observación de `STAGING_EXPIRED` y costo del cómputo local

Fecha: 2026-11-02. Épica «EP-09 — RAG». PR #375 (`fix/rag-advertencias`, base `origin/develop`).
Contratos: sin cambios (el evento `COURSE_MATERIAL_PUBLISHED` ya trae `ownership.uploaded_by`).
Migración Flyway: `V210__rag_job_uploaded_by.sql` (aditiva, nullable, `IF NOT EXISTS`). Aprobación explícita
de esquema solicitada y asentada en la revisión de la PR por el responsable técnico del tema (Lucas Quevedo Jaime,
AGENTS §3.1). Nació como V199 y quedó en V210 porque `develop` fue tomando V199 (backfill por organización),
V200 (distribución de pedidos de generación) y V201–V207 (economía de Créditos), y el #383 (V208 y V209,
rúbrica institucional) se integró antes.

---

## Decisión anterior

- Las llamadas RAG de la ingesta quedaban en `llm.ai_call_log` con `user_id = null` y el trabajo
  `llm.rag_ingestion_jobs` no guardaba quién subió el material.
- `observeMaterialResults` trataba como faltante un trabajo `DEAD_LETTER` con `last_error = STAGING_EXPIRED`
  y sin evento en el outbox, aunque ese vencimiento nunca emite evento.
- Cada llamada de `onnx-local` dejaba `event=ai_model_price_missing` porque el modelo no tiene fila en
  `ai_model_price`.

---

## Motivo

- Trazar quién subió cada material sin convertirlo en consumidor: las consultas de créditos
  (`CourseCreditSql.CANDIDATES`) y de consumo (`AiConsumptionRepository.consumedByUser`) toman cualquier
  `user_id` no nulo de `ai_call_log` como alumno. Un docente figuraría en créditos y con consumo imputado,
  y un presupuesto individual podría abrirle una cuenta `STUDENT`.
- Evitar el error espurio `Ingesta terminal sin resultado en outbox` al iniciar el servicio.
- Evitar el aviso periódico del modelo local sin cargar un precio que no acreditaría gratuidad.

---

## Regla vigente

1. **Uploader.** `ownership.uploaded_by` se guarda en `llm.rag_ingestion_jobs.uploaded_by` para los
   materiales `FILE`, `LINK` y `REPOSITORY`. Es nullable; los trabajos anteriores quedan en `null`. El
   worker **no** lo pone en el `AiCallScope`: las llamadas de ingesta siguen con `user_id = null` y no
   cuentan como alumno en créditos, consumo ni presupuesto individual.
2. **Herencia de usuario.** `RagEmbeddingPolicy.withCourseScope` hereda el usuario solo de un alcance RAG
   de la misma cohorte. El worker abre su alcance sin usuario, así que hoy no hereda ninguno.
3. **Observación.** `STAGING_EXPIRED` se excluye, igual que `MATERIAL_REMOVED` y `COURSE_RETIRED`, tanto
   de los totales (`results`, `failures`) como de los faltantes. Esos vencimientos no emiten evento, no
   cuentan como resultado ni como fallo en las métricas y no alertan.
4. **Costo local.** `AiCallCostCalculator` devuelve `0` sin aviso cuando
   `ProviderAvailabilityPort.isNonBillableLocalModel(provider, model)` lo certifica. No se carga fila en
   `ai_model_price` ni en `scripts/sql/ai-model-price-verificados.sql`. Un modelo local mal configurado,
   que el adaptador no certifica, sigue emitiendo `ai_model_price_missing`.

---

## Límites conocidos

- **Sin lector en producción.** `uploaded_by` solo se consulta por SQL sobre el trabajo; ningún endpoint ni
  log lo expone y no hay vínculo trabajo → `ai_call_log`. Sirve para saber quién subió un material, no
  para saber quién disparó una llamada.
- **Sin política de retención.** El identificador permanece en trabajos terminales (por ejemplo
  `STAGING_EXPIRED`, que solo limpia `url`).
- **Trabajo diferido sin evento.** Si `deferAndReport` no llega a encolar el evento y el trabajo vence en
  staging, ya no queda observado como faltante.
- **Dos definiciones de «local no facturable».** `ProviderCostQuotes.localModel` además exige proveedor
  `onnx-local` y credencial vinculada al despliegue; el calculador consulta solo al adaptador.
- **Orden de integración resuelto.** El #383 (`feature/rubric-authoring-plataforma`, V208 y V209) y el
  #384 (`feature/credits-history-domain`) ya se integraron en `develop`. Esta rama se actualizó con el merge
  de `origin/develop`, resolviendo la secuencia Flyway en V210 en `GatewayEconomicUpgradeIT`.
- **Constructor de AiCallCostCalculator.** El constructor de 2 parámetros sin `ProviderAvailabilityPort`
  es de paquete para evitar instancias accidentales en producción sin chequeo local; el constructor público
  vía Spring `@Autowired` inyecta obligatoriamente `ProviderAvailabilityPort`.
- **Variables REPOSITORY en compose.server.yaml.** Se incluye el reenvío de las variables de entorno de
  origen REPOSITORY (`LLM_RAG_SOURCES_REPOSITORY_*` y `LLM_RAG_REPOSITORY_TOKEN`, por defecto `false` y sin token)
  en `compose.server.yaml` para alinear el despliegue con la configuración existente del servidor.

---

## Fuentes

- Revisión del PR #375 (puntos de créditos/consumo, aprobación de la migración, precio en cero de
  `onnx-local`, tests de `withCourseScope` y de `STAGING_EXPIRED`).
- [`docs/03-capacidades-de-ia/08-registro-de-consumo-de-ia.md`](../03-capacidades-de-ia/08-registro-de-consumo-de-ia.md).
- [`docs/registro/2026-10-22-rag-sin-ia-embeddings-locales.md`](2026-10-22-rag-sin-ia-embeddings-locales.md).

---

## Documentos corregidos

- [`docs/03-capacidades-de-ia/08-registro-de-consumo-de-ia.md`](../03-capacidades-de-ia/08-registro-de-consumo-de-ia.md)
  (nueva fila para el cómputo local certificado).
- Este registro y su índice en [`docs/registro/README.md`](README.md).

---

## Documentos históricos relacionados

- [`docs/registro/2026-10-23-rag-docente-y-config-modelos.md`](2026-10-23-rag-docente-y-config-modelos.md):
  decidió no cargar precios sin fuente documentada; esta regla lo respeta.
- [`docs/registro/2026-10-22-rag-sin-ia-embeddings-locales.md`](2026-10-22-rag-sin-ia-embeddings-locales.md):
  origen de `STAGING_EXPIRED` en cohortes con embeddings externos.

---

## Responsable

- Implementación y arquitectura: Equipo `llm-service` (Tema 07) / Cátedra PIV.

---

## Evidencia de prueba

- `RagEmbeddingPolicyTest`: usuario no heredado desde TUTOR ni desde RAG de otra cohorte; heredado desde
  RAG de la misma cohorte.
- `RagIngestionJobWorkerTest.uploaderIsNotChargedAsTheCallUser`: con uploader presente, el alcance de la
  llamada queda con `userId` nulo.
- `AiCallCostCalculatorTest`: modelo certificado sin consulta al catálogo ni aviso; modelo no certificado
  con aviso `PROVIDER_FALLBACK`.
- `CourseMaterialListenerTest`: `uploaded_by` llega a la fuente en `FILE` y `REPOSITORY`.
- `RagIngestionJobRepositoryIT`: el uploader sobrevive a encolar y reclamar; los trabajos anteriores leen
  `null`.
- `RagMaterialResultEventsIT`: `STAGING_EXPIRED` sin outbox no cuenta ni figura como faltante; otro
  `DEAD_LETTER` sí.
- `QwenCatalogPriceIT`: `onnx-local` no tiene fila de precio.
- `GatewayEconomicUpgradeIT`: la secuencia de migraciones llega a V210 desde cada base histórica.

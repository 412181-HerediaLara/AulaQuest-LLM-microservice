# ADR-026 — Proveedor de embeddings del RAG (EP-09): se habilita Gemini por M1 como despliegue asignable

- **Estado:** Aceptado (2026-10-11) para **desarrollo** como **medida transitoria**. Habilita la
  **Opción B** de [ADR-023](ADR-023-proveedor-de-embeddings-rag.md) como proveedor real de embeddings
  del RAG, asignable por `function_model_config` a la función `embedding`. **Mientras rija esta medida,
  suspende para la ruta de embeddings del RAG la restricción de "embeddings locales, no por API" de
  ADR-006** (que recupera plena vigencia al revertir) y obliga a declarar a Google en el Anexo A de los
  T&C mientras Google sea el proveedor asignado. No es una decisión permanente: ver
  [Vigencia y reversión](#vigencia-y-reversión). No agrega migraciones. **Ojo con el reindexado:** el
  worker de reindexado (`llm.rag.reindex.enabled`, encendido por defecto) revectoriza solo los chunks
  generados con otro modelo apenas cambia la asignación (ver [Consecuencias](#consecuencias)).
  **Actualización (2026-10-13):** el equipo **adoptó ONNX local como default**
  ([registro](../../registro/2026-10-13-onnx-default-embeddings.md)), por lo que esta medida
  **entra en reversión** (ver [Vigencia y reversión](#vigencia-y-reversión)).
- **Fecha:** 2026-10-11
- **Origen:** rama `feature/ep09-asignar-proveedor-rag` (EP-09). Continúa LLM-EP09-H03.
- **Relación con otros ADR:** **suspende temporalmente** la restricción de ADR-006 solo para la ruta de
  embeddings del RAG mientras rija esta medida; ADR-006 no se deroga y recupera plena vigencia al
  revertir. Ejecuta el Pendiente #1 de ADR-023 ("si se eligiera B, un ADR que supersede ADR-006") en su
  forma transitoria. Se apoya en ADR-016
  (langchain4j dentro de los adapters) y ADR-003 (módulos `provider-*`). No reemplaza a
  [ADR-025](ADR-025-arquitectura-doble-implementacion-rag.md): ambos caminos (local y cloud) siguen
  existiendo y la elección final sigue siendo configuración.
- **Numeración:** ID local de la carpeta `adr/`; se toma 026 porque 001–025 ya están usados.

## Contexto

ADR-023 recomendó la **Opción A (ONNX local en proceso)** por privacidad del material del docente y
por conservar `vector(768)` sin migración, dejando la **Opción B (Gemini por M1)** documentada como
alternativa sujeta a aprobación formal y a la supersesión de ADR-006. El spike de medición
([Spike 04 §10.7.11](../../03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-rag-deterministico.md)
y [reporte de EP-09](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/comparacion-embeddings-gemini-embedding-001.md))
midió `gemini-embedding-001` (cloud) con `recall@1/3/5 = 100 %`, `MRR = 1.000` y latencia P50/P95 de
621/763 ms (números relativos sobre corpus sintético `DRAFT_PENDING_CATEDRA`).

El dueño de la tarea eligió la Opción B para esta rama. Faltaba lo que ADR-023 ya señalaba: el
adapter de Gemini **no implementaba** la operación de embeddings del SPI (`embeddings` era el
`default` que lanza `UNSUPPORTED_OPERATION`), por lo que asignar Gemini a `embedding` fallaba.

## Decisión

1. **Implementar `embed()` en `GeminiProviderAdapter`** con `GoogleAiEmbeddingModel` del artefacto
   `langchain4j-google-ai-gemini` (BOM 1.20.0, **sin dependencias Maven nuevas**), pidiendo
   `outputDimensionality = 768` y `taskType` según el rol del texto (`RETRIEVAL_QUERY` para la
   consulta del alumno, `RETRIEVAL_DOCUMENT` para los chunks). El adapter no decide el despliegue:
   solo vectoriza lo que el AI Gateway le pide, igual que `invoke`.
2. **Sostener el flujo ya existente de M1**: la credencial de Gemini se carga por la API de
   credenciales (`secrets.apiKey`, cifrada con `LLM_CREDENTIALS_MASTER_KEY`), se registra un
   `model_deployment` de `gemini-embedding-001` y se lo asigna a `ModelFunction.EMBEDDING` por
   `PUT /model-assignments/embedding`. No se agrega contrato público nuevo.
3. **Mantener `768` sin migración.** `EmbeddingInvocationService` ya valida 768 dims en `embed` y
   `embedBatch`; forzar `outputDimensionality = 768` en el adapter encaja con `vector(768)` y con
   `vector_cosine_ops` (el truncado no altera el ranking del coseno).
4. **No tocar `ProviderCapabilities`** (evita romper la compilación de los cuatro `provider-*`): la
   capacidad de embeddings se expresa con la implementación del método del SPI, no con un flag.

## Consecuencias

**Positivas**

- El material del docente ya puede indexarse con un proveedor real sin bloquearse por el modelo ONNX
  local ni por la distribución de sus archivos.
- Calidad de recuperación medida y en el techo del corpus sintético; latencia de red dentro de
  presupuesto para el chat.
- Un solo cambio de configuración para alternar entre `gemini` y `onnx-local` (o volver al fake):
  `RagChatService`/`RagIngestionService` no cambian.

**Negativas / costos**

- **Privacidad (RF-NFR-09, RSK-01):** el material completo del docente y cada pregunta del alumno
  viajan a Google. **Hay que declararlo en el Anexo A de los T&C** (E12-07) y revisar si los
  términos del tier usado permiten a Google usar los datos para mejorar productos.
- **Dependencia de red y cuota** en la ruta de la pregunta: una caída o un 429 de Google degrada la
  búsqueda RAG (el breaker del gateway ya lo contempla).
- **Costo recurrente por token** de ingesta y de consulta, según la tabla vigente de Google.
- Requiere que `LLM_CREDENTIALS_MASTER_KEY` esté configurada y que exista la credencial; sin ella,
  la función `embedding` no tiene despliegue y el RAG no indexa ni busca.
- **Cambiar la asignación revectoriza todo el material.** La búsqueda solo usa chunks del modelo activo
  (`PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL`). Hasta reindexar, el material ya cargado no se
  encuentra. El worker de reindexado (`llm.rag.reindex.enabled`, `true` por defecto, lotes de 32 cada
  30 s) lo revectoriza solo, y por lo tanto **envía a Google todo el material ya indexado**. Para
  evitarlo hay que apagarlo con `LLM_RAG_REINDEX_ENABLED=false` antes de asignar Gemini. Lo mismo, a la
  inversa, al revertir.
- **El umbral de abstención no se traslada.** `min_score` se calibra con el modelo de embeddings
  ([calibración de EP-09](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/calibracion-umbral.md),
  hecha con `multilingual-e5-base`): los puntajes de similitud de Gemini tienen otra distribución. Con
  Gemini asignado hay que repetir la calibración con `RagQualityCalibrationIT` antes de fijar el umbral.

**Neutras**

- La Opción A (ONNX local, `provider-onnx-local`) **sigue disponible** y es la opción que preserva
  la privacidad; este ADR no la deroga, solo habilita B como alternativa asignable.
- `function_model_config` y `ModelFunction.EMBEDDING` no cambian de forma.

## Vigencia y reversión

Esta decisión es **transitoria**: habilita la Opción B mientras no esté operativa la Opción A.

- **Fin de la medida:** cuando la Opción A (ONNX local, `provider-onnx-local`) esté operativa en el
  entorno objetivo, o por decisión del dueño de EP-09.
- **Reversión (sin código):** reasignar `function_model_config.embedding` a `onnx-local` (o al fake) con
  `PUT /model-assignments/embedding`. El `embed()` de Gemini queda como capacidad inerte.
- **Al revertir:** ADR-006 vuelve a regir; los chunks vectorizados con Gemini se reindexan con el modelo
  local (el worker lo hace solo si está encendido, ver pendiente #4); se puede retirar a Google del
  Anexo A si deja de usarse para embeddings.
- **Dueño del cierre:** responsable de EP-09.
- **Disparo (2026-10-13):** el equipo **adoptó ONNX local como default**, por lo que la **reversión
  queda decidida**: reasignar `embedding` a `onnx-local`, reindexar el material y retirar a Google del
  Anexo A. Ver [`2026-10-13-onnx-default-embeddings.md`](../../registro/2026-10-13-onnx-default-embeddings.md).

## Pendientes

1. Declarar a Google en el Anexo A de los T&C (E12-07) antes de usar material real.
2. Confirmar condiciones y cuotas del free tier / tier pago vigentes.
3. Medir latencia y costo en el pod objetivo con el corpus real de cátedra.
4. Decidir por entorno si el worker de reindexado queda encendido al cambiar de proveedor (hoy lo
   está por defecto y revectoriza todo el material con el modelo nuevo).
5. Definir la fecha/criterio de reversión de esta medida transitoria y confirmarlo con el responsable
   de EP-09.
6. Repetir la calibración del umbral de abstención con Gemini antes de fijar `min_score`.

## Referencias

- [ADR-023 — Proveedor real de embeddings para el RAG](ADR-023-proveedor-de-embeddings-rag.md)
- [ADR-006 — Embeddings locales, no por API](../02-decisiones-y-pendientes.md#adr-006--embeddings-locales-no-por-api)
- [ADR-016 — langchain4j como cliente de LLM](../02-decisiones-y-pendientes.md#adr-016--langchain4j-como-cliente-de-llm-y-capa-de-salida-estructurada)
- [Spike 04 — Automatización del RAG determinístico](../../03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-rag-deterministico.md)
- [Estado de EP-09](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/README.md)

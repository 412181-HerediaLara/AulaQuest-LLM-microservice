# ADR-025 — Arquitectura de la doble implementación de RAG (SIN IA vs. CON IA vs. capa de decisiones)

- **Estado:** Propuesto (2026-10-08) — redactado por pedido explícito del responsable de
  `LLM-EP09-SPIKE-01`. Congela la recomendación del spike
  [`04 — RAG comparado`](../../03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-de-rag.md);
  queda pendiente la **aceptación formal** por quien gobierna los ADR y el equipo (ver `Pendientes`).
- **Fecha:** 2026-10-08
- **Origen:** tarea **T7** de `LLM-EP09-SPIKE-01` (spike de la doble implementación de RAG), rama
  `feature/ep09-documentacion-contrato-y-spike`. Insumo: el informe comparado del spike `04`.
- **Relación con otros ADR:** se relaciona con el
  [ADR-006](../02-decisiones-y-pendientes.md#adr-006--embeddings-locales-no-por-api)
  ("Embeddings locales, no por API"): **este ADR confirma el proveedor local** (ver `Decisión`); la
  preferencia de soberanía de ADR-006 queda satisfecha y ADR-006 **recobra plena vigencia**.
  [ADR-026](ADR-026-proveedor-embeddings-rag-gemini.md) (Gemini por M1) fue una **medida
  transitoria** que este ADR **manda revertir** (ver `Pendientes` #14). Se apoya en
  [ADR-004](../02-decisiones-y-pendientes.md) (pgvector en el Postgres existente),
  [ADR-005](../02-decisiones-y-pendientes.md) (Java exclusivo),
  [ADR-016](../02-decisiones-y-pendientes.md) (langchain4j en los adapters) y
  [ADR-023](ADR-023-proveedor-de-embeddings-rag.md): **precisa su alcance** — ADR-023 aprobó
  implementar el adaptador local y sus dependencias, pero **no la adopción productiva** del
  proveedor ONNX; el proveedor (local vs. cloud) queda `(a medir)`. No crea tablas, migraciones ni
  dependencias nuevas.
- **Numeración:** ID local de la carpeta `adr/`; `025` era el próximo libre al redactar (001–024 ya
  usados entre esta carpeta y el registro narrado de
  [`02-decisiones-y-pendientes.md`](../02-decisiones-y-pendientes.md)).
  **Aviso de ambigüedad (2026-10-13):** hay un `ADR-025` **distinto** en el registro narrado
  ("Apelación y corrección de una nota") y un `ADR-024` distinto (clasificador de intención) frente al
  `ADR-024` de esta carpeta (dependencias OCR/migraciones RAG). Al citar, calificá la serie:
  **`ADR-025` (carpeta `adr/`)** vs. **`ADR-025` (registro narrado)**. Detalle en
  [`docs/registro/2026-10-13-numeracion-adr-colision.md`](../../registro/2026-10-13-numeracion-adr-colision.md).
- **Alcance de esta revisión (2026-10-09):** incorpora material ampliado del spike `04`
  (`§1.2`/`§4.9` contexto largo vs. recuperación, `§4.2.1` selección de embeddings, `§4.5`
  estrategias de recuperación, `§6`/`§6.1`/`§6.2` decisiones estructurales y de chunking, `§9.2`
  evidencia *IR ≠ RAG*, `§10` plan de medición por capas y `§10.6` casos límite de español). Todo lo
  incorporado queda como **método u opción documentada**: el proveedor de
  embeddings, la dimensión, el filtrado por metadatos, la granularidad, la cuantización, el chunking,
  la búsqueda agéntica/GraphRAG, el contexto largo y la capa de jueces **siguen pendientes de
  medición o de aprobación** (`AGENTS.md` §3). Este ADR **no cierra** ninguna de esas decisiones.
- **Alcance de esta revisión (2026-10-11):** incorpora el **contrato de entrada con Tema 02**
  (ingesta por referencia autorizada: eventos, URL prefirmada, referencia + hash, resultado por
  evento) desde el spike `04` §12.6. Es un contrato **acordado con Cursos, pendiente de
  implementación** (H05, T13–T33); no decide nada del modo de recuperación ni crea dependencias.
- **Alcance de esta revisión (2026-10-13):** sincroniza el ADR con evidencia **posterior** a su
  redacción, **sin cerrar la decisión estructural**. (a) **Embeddings:** el barrido se **corrió**
  (spike `04` §10.7.11 y reportes
  [`comparacion-embeddings-*.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/)
  del 2026-10-10) y **ADR-026** (Aceptado, 2026-10-11) habilita **Gemini por M1 como medida
  transitoria**; esto **actualiza** `Pendientes` #3 y #7 (proveedor y dimensión) pero **no elige al
  ganador final** ni fija el proveedor, que sigue siendo configuración. (b) **Contrato con Tema 02:**
  se **resuelven** tres de sus cuatro puntos abiertos —columnas `unit`/`topic` (migración
  `V97__rag_material_unit_topic.sql`), tope de **20 MB** fijado en el AsyncAPI y payload de
  `COURSE_ARCHIVED` confirmado (#3985)—; queda abierto solo `visibility`. (c) **Costo y K/MRR:** se
  midió el costo real de embeddings por M1 (290 llamadas, 728 839 tokens; con el precio verificado de
  Gemini, **≈ USD 0,109**) y se dejó una vista K/MRR sin migración; el costo **registrado** estaba en
  0 porque `ai_model_price` estaba **vacía** —se cargó el precio y se **verificó** (165 tokens →
  USD 0,00002475)—. El modo SIN IA sigue **sin implementar** y ninguna de las decisiones estructurales
  (`Pendientes` #4–#6, #9–#11) cambia. Detalle en
  [`medicion-costo-embeddings-y-vista-kmrr.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/medicion-costo-embeddings-y-vista-kmrr.md).

## Contexto

El Product Owner fijó como **premisa no negociable** que la plataforma implemente **dos modos de
RAG** —uno **SIN IA** (léxico/determinístico) y uno **CON IA** (embeddings + generación)— y evalúe
una **capa de decisiones tipadas** (JEV de TypeSafe) por encima de ambos. El spike `04` definió
**cómo** se implementa cada modo y **cómo conviven**, no si se hacen. Este ADR congela esa decisión
para que el primer recorrido RAG completo de S14 no se construya a ciegas.

Restricciones que enmarcan la decisión (verificadas en el repositorio):

| Hecho | Evidencia |
|---|---|
| `pgvector` ya está habilitado y `rag_chunks.embedding` es `vector(768)` con índice HNSW coseno | `V28__tutor_conversations_and_rag.sql` |
| Existe una implementación de embeddings local en proceso (ONNX, multilingual-e5-base, 768 dims), **apagada por defecto y sin modelo distribuido**; el equipo **la adoptó como default (2026-10-13)**, con la prueba de recursos en el pod pendiente de formalizar | `provider-onnx-local`, [ADR-023](ADR-023-proveedor-de-embeddings-rag.md), [`2026-10-13-onnx-default-embeddings.md`](../../registro/2026-10-13-onnx-default-embeddings.md) |
| Ya existe infraestructura de medición de recuperación (KPIs de EP-09, aislamiento por cohorte) | `V77__rag_benchmark_tables.sql`, `RagBenchmarkService` (HU #3999) |
| La plataforma usa Java/Spring exclusivo; toda llamada a un modelo pasa por el AI Gateway (M1) | ADR-005, ADR-001 |
| No se crean tablas, migraciones ni dependencias nuevas en este spike | Regla del spike y `AGENTS.md` §3 |
| La dimensión del embedding está fijada hoy en `vector(768)`; elegir otra dimensión en el barrido de selección exigiría migración | `V28__tutor_conversations_and_rag.sql`, spike `04` §4.2.1 |
| La FASE 1 (ingesta) no arranca de una subida propia: el material entra por **contrato con Tema 02** (evento `COURSE_MATERIAL_PUBLISHED`), se lee por **URL prefirmada** y se persiste **referencia + hash**, sin binario | AsyncAPI [material-ingesta](../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml), H05 (T13–T33), spike `04` §12.6 |

**La entrada de material no depende de la modalidad.** La doble implementación decide **cómo se
recupera y se sintetiza** (léxico vs. vectorial); el **contrato de entrada es común**: el material lo
posee **Tema 02** y llega por referencia autorizada (evento `COURSE_MATERIAL_PUBLISHED` /
`COURSE_MATERIAL_RETIRED`), se descarga por **URL prefirmada**, se verifica su **hash SHA-256** y se
persiste **referencia + hash** (sin binario). Ambos modos indexan el **mismo** material y respetan el
mismo aislamiento por `courseCohortId`. El contrato y sus puntos abiertos están detallados en el
spike `04` §12.6 y en el AsyncAPI de material-ingesta.

El **set de evaluación de recuperación** que el spike exige **ya existe** como suite de benchmark del
RAG; se **reutiliza** para medir, no se crea uno nuevo. Las mediciones cuantitativas siguen marcadas
`(a medir)` mientras no se corran con corpus real de cátedra.

El spike `04` fue **ampliado** con material que precisa métodos y añade opciones —por qué recuperar
en vez de embeber todo el corpus (`§1.2`, `§4.9`), cómo se elige el modelo de embeddings (`§4.2.1`),
qué estrategias de recuperación existen (`§4.5`), qué decisiones estructurales de indexación y
chunking hay (`§6`), la evidencia de que la relevancia de IR/MTEB no predice la calidad RAG (`§9.2`),
un plan de medición por capas (`§10`) y los casos límite de español (`§10.6`)—, **sin cerrar** ninguna
de las decisiones abiertas. Este ADR lo incorpora como **método/opción documentada** y deja explícito
qué sigue pendiente de medición o de aprobación (`AGENTS.md` §3).

## Opciones

### Modo SIN IA — motor léxico

- **A. PostgreSQL FTS nativo** (`tsvector` + GIN + `ts_rank_cd`) + compuerta + síntesis extractiva.
- **B. BM25 real en Postgres**: `pg_search` (ParadeDB, AGPL-3) o `pg_fts` (PostgreSQL 17+, licencia
  PostgreSQL). Suma una extensión a la base → requiere aprobación.
- **C. Lucene embebido** (Apache-2.0): BM25 real, en proceso, pero el índice vive fuera de la base.
- **D. Motor externo** (Meilisearch MIT/BUSL, Typesense GPL-3, OpenSearch, Elasticsearch): features
  (typo-tolerance, faceting, híbrido) al costo de operar otro servicio.
- **E. SQLite FTS5**: edge / un solo proceso; no multi-tenant.
- **Normalización de español (transversal):** el léxico y el tokenizador deben manejar **tildes y
  elisiones**, **vocabulario regional** (`celular`/`móvil`) e **idiomas anidados** (pregunta en un
  idioma sobre documentos en otro) (`§10.6`); el denso puede no distinguirlos.

### Modo CON IA

- **Embeddings:** local open-weights (Qwen3-Embedding, BGE-M3, multilingual-e5) vs. cloud (Gemini,
  OpenAI, Cohere, Voyage). **Sin decidir**: el local preserva soberanía y no tiene costo marginal,
  pero consume RAM/CPU del pod y ese costo todavía no se midió `(a medir)`.
- **Selección del modelo de embeddings (método):** barrido propio sobre corpus de cátedra, con
  chunking y LLM de síntesis **fijos** y a **dimensión igualada** (MRL), midiendo **relevancia de
  fragmento** —no nDCG de MTEB— (`§4.2.1`). **Método definido; proveedor y dimensión sin decidir.**
- **Filtrado por metadatos:** además de `scope_id`, filtrar por **tiempo/versión del documento**; el
  vector captura el tema, no los calificadores temporales (`§6`).
- **Granularidad:** indexar/recuperar en párrafo / sección / documento (parent-document) para
  mitigar el desajuste de longitud consulta↔documento (`§6`). **A evaluar.**
- **Almacenamiento de vectores:** embeddings **separados del índice** + cuantización (int8/binaria)
  como palanca de costo; permite re-embeddear sin reconstruir el índice (`§6`). **A medir.**
- **Runtime:** en proceso (ONNX/llama.cpp) vs. servicio aparte (TEI/Ollama); **en proceso solo si la
  medición de RAM/CPU lo permite**.
- **Base vectorial:** `pgvector` vs. motores dedicados (Qdrant, Milvus, Weaviate, …).
- **Recuperación (default):** denso puro, sparse, **híbrido + RRF**, multi-vector, query rewriting.
- **Recuperación (variantes documentadas, no adoptadas por defecto):** multi-query/HyDE, MMR,
  contextual retrieval, **búsqueda agéntica** y **GraphRAG/LazyGraphRAG** (`§4.5`); se adoptan solo si
  el set de recuperación o el diagnóstico por modo de fallo lo justifican. La búsqueda agéntica suma
  una llamada al modelo **por ronda** y GraphRAG exige una indexación costosa → fuera del alcance de
  adopción de este spike.
- **Contexto largo vs. recuperación:** la recuperación **sigue siendo el default**; embeber todo el
  corpus es defendible solo para corpus **estables y chicos** (< ~200.000 tokens) y sin requisito de
  cita por página (`§1.2`, `§4.9`). La caché de prefijos **abarata, no elimina** el costo por consulta.
- **Chunking (transversal a ambos modos):** baseline **recursive ~512 tokens + 10 % de solape**; solo
  añadir complejidad (semantic, parent-document, agentic) si `recall@5` no alcanza (~0.70) o el
  diagnóstico lo justifica (`§6.1`). **Cambiar estrategia/tamaño/solape obliga a re-indexar.**
- **Reranking:** opcional (cross-encoder local o API).
- **LLM de síntesis:** modelo económico **siempre detrás del AI Gateway**.

### Capa de decisiones

- **JEV (TypeSafe)**: API hosteada de decisiones tipadas (`choice`, `score`, `noul`); $0.042/1M de
  entrada; 70–500 ms; no es self-hosted.
- **Alternativas locales/on-prem**: `embedding-kNN`, Llama Prompt Guard 2, Llama Guard 3,
  structured outputs de un LLM barato, semantic-router.

## Comparación

### Modo SIN IA

| Criterio | A · PG `tsvector` | B · Postgres BM25 | C · Lucene | D · Externo | E · SQLite FTS5 |
|---|---|---|---|---|---|
| BM25 real | ❌ | ✅ | ✅ | ✅ (varía) | ✅ |
| Dependencia nueva | Ninguna | Extensión DB | Librería Maven | Servicio + librería | Librería |
| Servicio nuevo a operar | No | No | No | **Sí** | No |
| Una sola base / un solo backup | **Sí** | **Sí** | No | No | Sí |
| Costo marginal | $0 | $0 | $0 | costo de operar | $0 |
| Multi-tenant por `scope_id` | Sí | Sí | Manual | Sí | Manual |
| Latencia | `(a medir)` | `(a medir)` | `(a medir)` | <50 ms (publicado) | `(a medir)` |

### Modo CON IA

| Dimensión | Recomendado | Alternativa |
|---|---|---|
| Embeddings | **`(a medir)` — no decidido**: local open-weights (soberanía, $0 marginal, consume RAM/CPU) vs. cloud (sin RAM/CPU extra, manda el material afuera) | — |
| Base vectorial | `pgvector` HNSW coseno (sin servicio extra, filtro + similitud en una consulta) | Qdrant/Milvus/Weaviate a mayor escala `(a medir)` |
| Recuperación | Denso + híbrido RRF (un paso) | Denso puro si el léxico no aporta; multi-query/MMR/contextual **a evaluar** |
| Recuperación avanzada | *(no adoptada)* | Búsqueda agéntica y GraphRAG/LazyGraphRAG, solo para preguntas multi-paso/globales (`§4.5`) |
| Contexto largo | Recuperación (default) | Corpus estable < ~200K tokens sin cita, **a evaluar** (`§4.9`) |
| Chunking | Recursive ~512 tokens + 10 % solape (baseline) | Semantic/parent-document/agentic si `recall@5` no alcanza (`§6.1`) |
| Reranking | Opcional (cross-encoder sobre top-K) | — |
| LLM de síntesis | Modelo económico vía AI Gateway | — |
| Selección de embeddings | Barrido propio sobre corpus, dimensión igualada (`§4.2.1`) | Elegir por MTEB/IR (no predicen la calidad RAG) |
| Filtrado por metadatos | `scope_id` **+** tiempo/versión del documento (`§6`) | Solo `scope_id` |
| Granularidad | Párrafo/sección/documento (parent-document), **a evaluar** | Chunk único fijo |
| Almacenamiento de vectores | Separado del índice; cuantización como palanca, **a medir** | Embedding embebido en el índice |

### Capa de decisiones

| Criterio | JEV (hosteada) | Alternativa on-prem |
|---|---|---|
| Latencia | 70–500 ms (mediana ~171 ms) | `embedding-kNN` 4 ms · Prompt Guard 2 9.7 ms |
| Costo | $0.042/1M in ($0.021/1.000 judgments) | $0 marginal (costo de cómputo) |
| Soberanía | Baja (la consulta sale del entorno) | Alta (no manda datos afuera) |
| Calibración | Sí (Brier 0.043) | Requiere montar y mantener el modelo |

> Cifras de proveedores: foto con fecha del spike `04` §4–§5 (Octubre 2026); se reverifican en la
> página oficial antes de fijarlas. Las `(a medir)` se completan con el plan del spike §10.

## Decisión

Se adopta la **doble implementación** con el siguiente dictamen por caso:

1. **RAG SIN IA — PostgreSQL FTS nativo (`tsvector` + GIN) + compuerta de abstención + síntesis
   extractiva por plantilla.** Sin dependencias ni servicios nuevos, mismo backup y transacción,
   costo $0, offline y aislamiento por `scope_id` en una sola base.
   *Alternativa/fallback:* **BM25 real** (`pg_search`/`pg_fts`) o **Lucene embebido** si la calidad
   léxica medida no alcanza, previa aprobación de la dependencia.

2. **RAG CON IA — `pgvector` HNSW coseno + híbrido RRF + reranker opcional + LLM de síntesis por el
   AI Gateway.** Máxima calidad semántica sin sumar base de datos.
   **El proveedor de embeddings queda decidido (2026-10-13): ONNX local en proceso**
   (`provider-onnx-local`, `multilingual-e5-base`, 768 dims). Es la decisión del equipo sobre la
   Opción A de ADR-023: preserva la soberanía, conserva `vector(768)` sin migración y no tiene costo
   marginal. La respalda el barrido del spike `04` §10.7.11 (e5-base, `nomic`, Jina y Gemini en
   `recall@3` 100 %; mpnet 93,3 %) y el footprint del ONNX (**~0,21–0,62 GiB** marginales en el host
   de desarrollo). **ADR-026** (Gemini por M1) queda como **medida transitoria a revertir** (ver
   `Pendientes` #14).
   *Salvedad de evidencia.* La **prueba de recursos en el pod objetivo** la realizó **F. Soria** y
   **no está documentada en el repo**; por eso la adopción se registra como **decisión del equipo**
   con la **formalización de esa medición como pendiente** (`Pendientes` #3). Hasta formalizarla, este
   ADR **no cita cifras del pod**.
   *Alternativa/fallback:* cambiar el proveedor de embeddings por configuración (misma base y mismo
   contrato); el material ya vectorizado se reindexa (worker por `embedding_model`).

   **Método de decisión (ejecutado).** El **barrido propio** del spike `04` `§4.2.1` —chunking y LLM
   de síntesis fijos, **dimensión igualada** y medición de **relevancia de fragmento**, no de nDCG de
   MTEB— ya se corrió (spike `04` §10.7.11); MTEB **solo acorta la lista**. Con eso el **proveedor
   local queda adoptado** y la **dimensión** se mantiene en `vector(768)` (e5-base es 768 nativo),
   **sin migración**. Guardar los embeddings **separados del índice** sigue siendo la palanca para
   reelegir el modelo sin reconstruir el índice; cambiar la **dimensión** respecto de `vector(768)`
   exigiría **migración/aprobación** (`AGENTS.md` §3).

3. **Capa de decisiones (JEV) — optativa y detrás de un puerto (`DecisionPort`), con JEV como uno de
   los proveedores posibles.** Se adopta **solo si su costo/latencia medidos se justifican** frente a
   un clasificador local (`embedding-kNN`, Llama Prompt Guard 2) o a structured outputs. Bajo el modo
   CON IA filtra consultas sin sustento antes de gastar tokens; bajo el modo SIN IA elige la mejor
   plantilla/extracto. **No es requisito** para que el RAG funcione.
   *Nota de estado (2026-10-25):* Jev se adopta solo como modelo `decision` elegible en el clasificador
   del tutor y en la moderación del chat, a través del AI Gateway (no como `DecisionPort` aparte);
   RAG/grounding siguen sin adoptar.

4. **Contrato común y conmutación/fallback.** Ambos modos exponen el **mismo contrato de salida**
   (respuesta + citas + estado) detrás de puertos. La selección de modo es por **configuración
   externa** (no hardcodeada) y existe **fallback automático CON IA → SIN IA** ante cuota agotada,
   red caída o breaker abierto, devolviendo la respuesta con el mismo contrato (no un 500 crudo),
   trazable por `traceparent`/`X-Request-Id`. **Paridad de pruebas** en CI para ambos modos.

5. **Medición con la misma vara.** Cada modo se evalúa con los mismos criterios (funcional con cita
   verificable, costo, estabilidad, escalabilidad, integración, soberanía, latencia, determinismo)
   y sobre el **set de recuperación ya existente** (`RagBenchmarkService`, KPIs de EP-09). MTEB **no
   decide**; solo acorta la lista.

   **Evidencia que refuerza el dictamen (IR ≠ RAG).** La relevancia que aprende un recuperador sobre
   datos de IR puede ser inconsistente en RAG: la que importa es la que permite **generar la respuesta
   correcta** (`§9.2`, Open-RAG, ICML). De ahí que (a) MTEB/IR **no** predigan la calidad RAG y (b)
   invertir en **recuperación** (reranking, híbrido) rinda más que agrandar el LLM. El *fine-tuning*
   end-to-end del recuperador queda como **opción documentada**, hoy fuera de alcance por ADR-005
   (Java exclusivo) y ausencia de GPU.

   **Plan de medición por capas (`§10.1`–`§10.4`; no implementado en este ADR).** La medición se
   organiza en tres capas: (1) métricas **ya medidas** por el benchmark (`recall@3` KPI fijo,
   `citation_rate`, `abstention_rate`, cruces de cohorte; HU #3999), que se **reutilizan**; (2)
   **calidad de recuperación** con juez LLM (relevancia de fragmento/contexto, precision, fidelidad,
   cobertura) sobre **muestra**; y (3) **operativa por modo** (latencia P50/P95, RAM/CPU, storage,
   costo). Ninguna capa se implementa en este ADR.

### Proceso operativo del modo SIN IA

El **cómo** detallado —flujo completo, DDL `rag_chunks_lexical`, puertos `LexicalIndexPort` /
`LexicalSearchPort` y plan de pruebas— vive en el spike
[`04` §3.4 y §12](../../03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-de-rag.md)
y **no se duplica acá**. Esta subsección fija a nivel de decisión las dos fases, los componentes del
código vigente en cada paso y los puntos que no admiten improvisación (`AGENTS.md` §3).

#### Fase 1 — Ingesta (una vez, o al cambiar el corpus)

| Paso | Qué se hace | Componente vigente / artefacto |
|---|---|---|
| 1 | Recibir el **evento de material** de Tema 02 (`COURSE_MATERIAL_PUBLISHED`) y **encolar** el trabajo | `CourseMaterialListener` (adaptador Kafka) |
| 2 | **Descargar** el objeto por URL prefirmada y **verificar** el `contentHash` (SHA-256) | *(nuevo)* cliente de descarga + verificación |
| 3 | Extraer texto por página | `TikaDocumentExtractionAdapter`, `PdfBoxTableExtractionAdapter`, `TesseractOcrAdapter` |
| 4 | Chunking estructural determinístico (encabezados + párrafos; 300–500 palabras; bloques atómicos enteros) | `TextChunker` |
| 5 | Metadatos por chunk (`document_id`, `course_cohort_id`, `page_number`, `section_title`, `content_hash`, idioma, visibilidad) + dedup (exacto por `content_hash`; casi-duplicados intra-documento con SimHash, spike `04` `§6.3`) + persistir `object_ref` (sin binario) | `RagMaterialIndexer` / `RagIngestionService` |
| 6 | Indexar en **FTS nativo**: `tsvector` generado (`setweight` título 'A' + contenido 'B') + índice **GIN** + índice por `scope_id` | *(nuevo)* `LexicalIndexPort` |
| 7 | Un fallo de embeddings **no aborta** la ingesta (clasifica y queda recuperable); publicar `MATERIAL_INDEXED` / `MATERIAL_INDEXING_FAILED` | ya cubierto por el pipeline actual |

La ingesta entra por el **contrato con Tema 02** (spike `04` §12.6): el archivo es de Cursos, Tema 07
lo lee por referencia y persiste referencia + hash. La **modalidad de recuperación no cambia este
paso**.

La ingesta es **idempotente por `content_hash`** y mantiene el **aislamiento por `course_cohort_id`**
(partición obligatoria).

#### Fase 2 — Consulta (por pregunta)

| Paso | Qué se hace | Componente vigente / artefacto |
|---|---|---|
| 1 | Filtro duro por documentos **activos** de la cohorte | `RagDocumentRepository.findActiveByCourse` |
| 2 | Guardarraíl de entrada; si falla → `BLOCKED_*` sin retrieval | `RagQueryGuardrail` |
| 3 | Tokenizar + stemming español (tildes/elisiones, vocabulario regional, idiomas anidados) | *(nuevo)* adaptador léxico |
| 4 | Buscar por `ts_rank_cd` con `ORDER BY score DESC LIMIT :topK` | *(nuevo)* `LexicalSearchPort` |
| 5 | **Compuerta de soporte**: `score ≥ minScore` **y** `chunks ≥ minChunks` | `SupportPolicy` |
| 6 | Sin soporte → **abstención formal** (0 tokens, sin red) | `RagChatService` (`ABSTAINED_INSUFFICIENT_SUPPORT`) |
| 7 | Con soporte → **síntesis extractiva** por plantilla + citas verbatim `documento · página` (compatible con `RagSourceCitation`; la sección no se cita) | `RagCitationFactory` |
| 8 | Observabilidad: latencia de retrieval, mejor score, motivo de abstención | `RagMetrics` |

```mermaid
flowchart TD
    subgraph ING["FASE 1 · INGESTA (una vez / al cambiar el corpus)"]
        A1["Extraer texto por página<br/>(Tika / PDFBox / OCR)"] --> A2["Chunking estructural<br/>determinístico (TextChunker)"]
        A2 --> A3["Metadatos + dedup<br/>content_hash"]
        A3 --> A4["Indexar FTS nativo:<br/>tsvector + GIN + scope_id"]
    end

    subgraph QRY["FASE 2 · CONSULTA (por pregunta)"]
        B1["Pregunta + fuentes autorizadas"] --> B2["Filtro duro por curso_cohort_id<br/>(documentos activos)"]
        B2 --> B3["Guardarraíl de entrada<br/>(RagQueryGuardrail)"]
        B3 -- "bloqueada" --> B0["BLOCKED_*<br/>(sin retrieval)"]
        B3 -- "válida" --> B4["Tokenizar + stemming español"]
        B4 --> B5["Buscar ts_rank_cd<br/>ORDER BY score LIMIT topK"]
        B5 --> B6{"Compuerta de soporte:<br/>score ≥ minScore y<br/>chunks ≥ minChunks?"}
        B6 -- "No" --> B7["Abstención formal<br/>(0 tokens, sin red)"]
        B6 -- "Sí" --> B8["Síntesis extractiva<br/>plantilla + citas verbatim"]
        B8 --> B9["Respuesta con cita<br/>(o abstención)"]
    end
```

#### Convivencia con el modo CON IA (fallback)

Los dos modos exponen el **mismo contrato de salida** (`RagChatResponse` **sin cambios**), detrás de
puertos, con **selección de modalidad por configuración externa** y **fallback automático CON IA →
SIN IA** ante cuota agotada, red caída o breaker abierto. Nunca se devuelve un `500` crudo. La
**modalidad usada es interna** (configuración, auditoría, `RagMetrics` y `traceparent`/`X-Request-Id`):
**no se agrega un campo al contrato**.

```mermaid
flowchart TD
    Q["Consulta"] --> ORQ["Orquestador RAG<br/>(contrato único)"]
    ORQ --> SEL{"Modalidad CON IA<br/>disponible?"}
    SEL -- "Sí (default)" --> IA["Retrieval denso (pgvector)<br/>+ LLM vía AI Gateway"]
    SEL -- "No / por config" --> NO["Retrieval léxico (FTS)<br/>+ síntesis extractiva"]
    IA -- "cuota agotada / red caída /<br/>breaker abierto" --> NO
    IA --> OUT["Respuesta + citas<br/>(modalidad interna, trazable)"]
    NO --> OUT
```

#### Parámetros y compuerta

- `minScore`, `topK` y `minChunks` son **configurables administrables** (`RagSupportSettingsPort`),
  no constantes en código; un cambio aplica **sin redeploy**.
- La calibración del modo léxico prioriza **precision**: en la síntesis extractiva un fragmento
  irrelevante sobre el umbral se **cita textualmente** y contamina la respuesta (no hay LLM que lo
  filtre).
- **Rango del score por modalidad (regla de dominio).** El score de coseno vive en `[-1,1]` y el de
  `ts_rank_cd` en un rango no acotado y creciente. La compuerta `SupportPolicy` no compara rangos
  distintos "a ojo": se adopta como regla de dominio que **el adaptador léxico normaliza su score a
  `[0,1]`** antes de entregarlo a `RagCitationFactory` y a la compuerta, de modo que `minScore`
  conserva una semántica única. La regla vive en `domain`, no en el adapter. *(Cierra `§12.3 #1` del
  spike `04`.)*
- **Normalización única.** El `ts_rank_cd` de la consulta se toma **sin** el flag de normalización de
  Postgres (`32`): el rango crudo se acota a `[0,1)` **una sola vez** en `LexicalScoreNormalizer`
  (`domain`). Aplicar la normalización dos veces (flag `32` **y** el normalizador) capa el score en
  `[0, 0,5)`; con un `minScore` calibrado a 0,5 o más, el modo SIN IA y el fallback quedarían siempre
  en abstención.
- **Decisión abierta — umbral por modalidad.** Aun normalizado, el rank léxico y el coseno **no** son
  estrictamente comparables entre sí; al calibrar es esperable necesitar un `minScore` **por
  modalidad**. Implementarlo exige **migración** de `rag_support_settings` (aprobación `AGENTS.md`
  §3). Mientras tanto, `minScore = -1` (migración `V56`) es el default permisivo y no altera el
  comportamiento.

#### Pendiente de aprobación (`AGENTS.md` §3) — fuera de esta decisión

1. **Migración Flyway** del índice léxico (`rag_chunks_lexical`, `tsvector` + GIN, alineado a
   `course_cohort_id UUID` y schema `llm`).
2. **Dependencia nueva** solo si se adopta BM25 real (`pg_search`/`pg_fts`) o Lucene como fallback.

**No hay cambio de contrato OpenAPI:** el modo SIN IA reutiliza `RagChatResponse` sin campos nuevos.
Ninguno de estos puntos se da por hecho en este ADR.

#### Cierre del modo SIN IA (alcance congelado)

El modo SIN IA queda **especificado por completo** para implementarse; no quedan huecos de diseño.

**Baseline (entra, sin dependencias nuevas):**
- Motor léxico FTS nativo (`tsvector` + GIN + `ts_rank_cd`).
- Dedup exacto por `content_hash` + casi-duplicados **intra-documento** con SimHash (spike `04` `§6.3`).
- Normalización de español en la tokenización (tildes/elisiones).
- Síntesis extractiva por plantilla + citas verbatim.
- Selector de modalidad por config + fallback CON IA → SIN IA; **mismo contrato** (la modalidad es
  interna, no un campo de la respuesta).

**Diferido (con disparador medible, no adoptado):**
- BM25 real (`pg_search`/`pg_fts`) o Lucene → sólo si `recall@3 < 85 %` (Pendientes #4).
- Dedup **cross-corpus** (MinHash + LSH) → sólo si se miden duplicados entre documentos (`§6.3`).
- Híbrido RRF / MMR / reranking / semantic cache → fuera del baseline.

**Estado de implementación: Pendiente.** Ninguna tarea del modo SIN IA está construida hoy; el
servicio sólo tiene el camino vectorial. La historia de ejecución es **HU-A `LLM-EP09-H10`** (modo
SIN IA: indexado + consulta + conmutación; **consolida las ex-HU-A y HU-B**), detallada en el spike
`04` `§11`.

#### Acoplamiento al contrato vigente (estricto)

El modo SIN IA **reutiliza el contrato existente sin cambios**. Mapeo de cada campo de
`RagChatResponse`:

| Campo | Modo SIN IA |
|---|---|
| `respuesta` | Síntesis extractiva por plantilla (sin LLM) |
| `estado` | `OK` o `ABSTAINED_INSUFFICIENT_SUPPORT` (reusa el enum); `BLOCKED_*` del guardarraíl |
| `mensaje_validacion` | Explicación de la abstención |
| `tokens_gastados` | `0` (no hay modelo) |
| `cached` | Igual (caché por `docKey` + pregunta) |
| `rol_tutor` | Igual (`Profesor Tutor Pedagógico`) |
| `fuentes[]` | `RagSourceCitation` sin cambios (`documento · página · chunk_index · score · extracto`) |
| `conversacion_id` | Igual |

**Cambios internos (no contrato):** `MaterialRetrievalPort` (texto + vector opcional) + `RagModalitySelector`,
que parten `RagChatService.doRespond` —hoy **embebe la pregunta antes de recuperar**—; `LexicalIndexPort`;
y la migración del índice. `section_title`/`idioma`/`visibility`/`instruction_suspect` son **metadata del
índice** (ranking), **no** del contrato; `section_title` alimenta el `setweight` 'A' del `tsvector`.

## Consecuencias

**Positivas**

- La decisión queda escrita y versionada: el primer recorrido RAG de S14 no se construye a ciegas.
- El modo SIN IA garantiza **disponibilidad y costo predecible** (sin red, determinístico, $0
  marginal); el modo CON IA da calidad semántica cuando está disponible.
- `pgvector` evita una base extra; el aislamiento por `scope_id` y la transaccionalidad salen gratis
  al compartir la base.
- La capa de decisiones queda **desacoplada** (puerto + fallback), evitando acoplarse a JEV.

**Negativas / costos**

- **Dos modos a mantener** y probar (paridad en CI), con más superficie de operación.
- Adoptar BM25 real, JEV o un runtime de embeddings con dependencias nuevas exige **aprobación
  explícita** (`AGENTS.md` §3), fuera del alcance de este ADR.
  *Nota de estado (2026-10-25):* Jev se adopta solo como modelo `decision` elegible en el clasificador
  del tutor y en la moderación del chat, a través del AI Gateway (no como `DecisionPort` aparte);
  RAG/grounding siguen sin adoptar.
- Las cifras de latencia, costo y calidad siguen `(a medir)` hasta correr el set de recuperación con
  corpus real de cátedra.
- **El embedding local (ONNX) consume RAM/CPU del pod**: la ingesta de un PDF grande compite con el
  tutor en el mismo proceso. Footprint de referencia (host de desarrollo, 2026-10-10): **~0,21–0,62
  GiB** marginales según el modelo int8 y **~14–35 ms de CPU por consulta**. El equipo **adoptó ONNX
  como default**; la **prueba de recursos en el pod (F. Soria) no está documentada** y su
  formalización es `Pendientes` #3. Mitigación operativa: ingesta por cola interna con concurrencia
  acotada.
- El modo CON IA depende de red/cuota salvo que se usen embeddings locales; JEV, al ser API hosteada,
  traslada la misma consideración de soberanía que un embedding cloud.
- **Fiabilidad medida de los embeddings cloud (2026-10-13).** En la corrida real, el **38 % de las
  llamadas de embedding** (112/291) terminó en `PROVIDER_ERROR` (666 752 tokens desperdiciados) y 2
  en `BREAKER_OPEN`. Es específico del **camino cloud (Gemini)**: con ONNX local desaparece el riesgo
  de red/cuota del embedding (queda solo para el LLM de síntesis). El fallback CON IA → SIN IA debe
  cubrir esa degradación; conviene vigilar el ratio de errores por proveedor.

**Opciones documentadas, pendientes de medición o aprobación (no adoptadas por este ADR)**

- **Dimensión del embedding vs. `vector(768)` fijo.** El barrido `§4.2.1` ya se corrió (spike `04`
  §10.7.11): los candidatos medibles por el pipeline real (e5-base, `nomic`, mpnet y Gemini con
  `outputDimensionality=768`) **entran en `vector(768)` sin migración**; `e5-small` (384) y `bge-m3`
  (1024) solo se midieron por la **Vía A**. Elegir una dimensión MRL distinta (384/512) exige
  **migración**; la separación embeddings↔índice permite re-embeddear sin reconstruir el índice,
  pero cambiar la dimensión queda sujeto a aprobación (`AGENTS.md` §3). **La dimensión sigue sin
  decidirse.**
- **Filtrado por metadatos de tiempo/versión** además de `scope_id` (`§6`): mejora las consultas con
  calificadores temporales o de versión; impacta el índice y el contrato de consulta.
- **Granularidad múltiple (parent-document)** (`§6`): mitiga el desajuste de longitud
  consulta↔documento; es una decisión de indexación **a evaluar**.
- **Cuantización de vectores (int8/binaria)** (`§6`): palanca de storage/latencia; **a medir**.
- **Juez LLM para la calidad de recuperación** (`§10.1` Capa 2): agrega el riesgo de **sesgo o no
  reproducibilidad** del juicio, mitigado fijando prompt, muestreo y **versión del juicio** (`§10.5`).
- **Caching semántico y compresión de contexto** (`§6.2`): palancas de costo/latencia; el caché
  semántico exige **tabla/proceso nuevo** (migración, aprobación §3).
- **Fine-tuning end-to-end del recuperador** (`§9.2`): opción **documentada**, fuera de alcance por
  ADR-005 (Java exclusivo) y ausencia de GPU.
- **Contexto largo y caché de prefijos** (`§1.2`, `§4.9`): la aritmética ilustrativa del spike
  (no medición propia) pone el RAG híbrido en ~2,5× menos costo por consulta que la base completa en
  caché; el costo por consulta sigue `(a medir)`.
- **Estrategias de recuperación avanzadas** (`§4.5`): multi-query/HyDE, MMR y contextual retrieval
  quedan **documentadas**; se adoptan solo si el set o el diagnóstico por modo de fallo lo justifican.
- **Búsqueda agéntica y GraphRAG/LazyGraphRAG** (`§4.5`): **documentadas, no adoptadas**; reservadas a
  preguntas multi-paso o globales, con rondas y costo acotados.
- **Chunking** (`§6.1`): cambiar estrategia, tamaño o solape **obliga a re-indexar** (reutiliza el
  worker de reindexado por `embedding_model`, `V58`); baseline **recursive ~512 tokens + 10 % solape**.
- **Recuperación multimodal por página (ColPali)** (`§4.5`): opción **documentada**, no adoptada; la
  ingesta visual ya se cubre con el pipeline determinístico del spike multifuente.
- **Normalización de español** (`§10.6`): tildes/elisiones, vocabulario regional e idiomas anidados;
  afecta al léxico y al tokenizador, no necesariamente al modelo.

**Neutras**

- `pgvector` ya estaba habilitado y `vector(768)` se conserva (ADR-023); no hay migración.
- El informe del spike `04` y la historia del spike quedan enlazados a este ADR.

## Pendientes

1. **Aceptación formal** de este ADR por quien gobierna los ADR y el equipo; al aceptarse, pasar el
   estado a `Aceptado` con fecha y responsable.
2. **Corrida del set de recuperación** con material real de la cátedra para completar las celdas
   `(a medir)` (recall@K, latencia P50/P95, costo) y confirmar/ajustar el dictamen.
3. **Formalizar la medición de recursos del pod y la calidad con corpus real.** El **proveedor está
   decidido (ONNX local)**; falta **documentar** la prueba de recursos en el pod objetivo (realizada
   por **F. Soria**, sin reporte en el repo) y **correr el set con corpus real de cátedra** (`#4000`).
   Mientras no exista el reporte, este ADR **no cita cifras del pod**.
4. **BM25 real / Lucene (sólo con disparador).** Se propone sólo si la medición del baseline FTS
   arroja `recall@3 < 85 %` o el diagnóstico por modo de fallo lo justifica; implica dependencia nueva
   (aprobación `AGENTS.md` §3).
5. Si se adopta JEV, **aprobación de la dependencia/proveedor** y del cambio de contrato de
   consumidor; si no, quedarse con un clasificador local detrás de `DecisionPort`.
6. **Historia de implementación derivada propuesta** (no cargada en Taiga): **HU-A
   `LLM-EP09-H10`** (modo SIN IA: indexado con y sin IA, `LexicalIndexPort`, consulta con contrato
   único, selector de modalidad y fallback trazable — **consolida las ex-HU-A y HU-B**), detallada en
   el spike `04` §11; extiende H01/H02. **No activa cambio de contrato OpenAPI** (el modo SIN IA
   reutiliza `RagChatResponse`); sí activa la aprobación de `AGENTS.md` §3 de la migración del índice
   léxico, y la de dependencias BM25/Lucene (solo si se adoptan).
7. **Dimensión y almacenamiento de embeddings.** Decidir dimensión y separación del índice con el
   barrido `§4.2.1`, **ya corrido** (spike `04` §10.7.11): los finalistas medibles por el pipeline
   real entran en `vector(768)` **sin migración**. Si la dimensión elegida difiere de `vector(768)`,
   requiere migración (aprobación §3).
8. **Completar el plan de medición por capas** (`§10.1`–`§10.4`) al correr el set con corpus real de
   cátedra (`#4000`), incluyendo la **vista parametrizable de K/MRR** (sin migración) y la mitigación
   del **riesgo del juez LLM** (`§10.5`). La vista K/MRR ya tiene su **consulta de referencia** y se
   validó con una corrida persistida sobre el corpus sintético (recall@1/@3/@5 = 100 %, MRR = 1.000;
   valores relativos): ojo, `rank_found` está **acotado a 3**, así que K>3 se calcula desde
   `retrieved_chunk_ids`, no de esa columna.
9. **Opciones estructurales a evaluar** (`§6`–`§6.2`): filtrado por metadatos de tiempo/versión,
   granularidad múltiple, cuantización y caché semántico. Cada adopción exige su propia aprobación §3;
   el ADR **no** las da por adoptadas.
10. **Contexto largo y estrategias de recuperación avanzadas** (`§1.2`, `§4.5`, `§4.9`): evaluar
    contra el set si el corpus admite contexto completo (< ~200.000 tokens estables y sin cita por
    página) y si conviene multi-query/HyDE, MMR o contextual retrieval; la búsqueda agéntica y
    GraphRAG/LazyGraphRAG quedan **fuera** de adopción. El chunking baseline (`§6.1`) es recursive
    ~512 tokens + 10 % solape, y cambiarlo **obliga a re-indexar**.
11. **Dedup cross-corpus (sólo con disparador).** Adoptar MinHash + LSH con tabla de firmas si se
    miden casi-duplicados **entre** documentos; hoy el baseline deduplica sólo intra-documento
    (spike `04` `§6.3`). Implica migración + dependencia (aprobación `AGENTS.md` §3).
12. **Puntos abiertos del contrato con Tema 02** (spike `04` §12.6). **Resueltos (2026-10-13):**
    columnas `unit`/`topic` (migración `V97__rag_material_unit_topic.sql`, #3964), tope de tamaño
    fijado en **20 MB** en el AsyncAPI y payload de `COURSE_ARCHIVED` **confirmado** con Cursos
    (#3985, `docs/registro/2026-10-12-course-archived-payload.md`). **Abierto:** `visibility` del
    material (`STUDENT`/`TEACHER`), presente en la adenda borrador pero **ausente** del AsyncAPI
    publicado; debe conciliarse antes de usarlo para separar teoría de soluciones. El contrato de
    ingesta lo implementa **`LLM-EP09-H05`** (T13–T33), no este ADR.
13. **Registro de costo de IA.** Mantener `llm.ai_model_price` **cargada**: sin fila de precio el
    servicio graba `cost_usd = 0` (verificado el 2026-10-13, ver reporte de medición). Confirmar el
    precio de `gemini-embedding-001` con el dueño del costo y decidir si se recalculan las llamadas
    históricas que quedaron en `0`.
14. **Revertir la medida transitoria de ADR-026 (Gemini).** Al adoptarse ONNX: reasignar
    `function_model_config.embedding` a `onnx-local`, **reindexar** el material ya vectorizado con
    Gemini (worker por `embedding_model`) y retirar a Google del Anexo A de los T&C. El `UPDATE`
    masivo de reindexado requiere autorización explícita (`AGENTS.md` §3).

## Referencias

- Informe comparado: [`04 — RAG comparado (SIN IA vs. CON IA vs. capa de decisiones con JEV)`](../../03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-de-rag.md).
- Detalle del modo SIN IA y del dedup: spike `04` `§3` (motor léxico), `§6.3` (dedup de casi-duplicados) y `§12` (proceso operativo).
- Contrato de ingesta con Tema 02: AsyncAPI [`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml) y adenda borrador [`tema-02-adenda-ingesta-rag-borrador.md`](../../contracts/equipos/tema-02-adenda-ingesta-rag-borrador.md) (spike `04` §12.6; implementación H05, T13–T33).
- Spike multifuente: [`02 — Spike RAG multifuente`](../../03-capacidades-de-ia/rag-e-ingesta/02-spike-rag-multifuente.md) y [`01 — Almacenamiento e ingesta`](../../03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md).
- Historia y tareas: [`spike-01-rag-comparado.md`](../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-09/spike-01-rag-comparado.md) · [`spike-01.md`](../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/tareas/ep-09/spike-01.md).
- Medición de embeddings (2026-10-10): spike `04` §10.7 (protocolo) y §10.7.11 (resultados) y los
  reportes [`comparacion-embeddings-*.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/README.md)
  y `via-b-*.md` (e5-base/-small, mpnet, `nomic`, Jina y Gemini); decisión transitoria del cloud en
  [ADR-026](ADR-026-proveedor-embeddings-rag-gemini.md).
- Medición de costo y vista K/MRR (2026-10-13): [`medicion-costo-embeddings-y-vista-kmrr.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/medicion-costo-embeddings-y-vista-kmrr.md)
  (costo real de embeddings por M1, precio cargado y verificado, y consulta parametrizable de K/MRR;
  spike `04` §10.7.12).
- ADR relacionados: [ADR-023](ADR-023-proveedor-de-embeddings-rag.md), [ADR-024](ADR-024-aprobacion-dependencias-ocr-y-migraciones-rag.md), [ADR-026](ADR-026-proveedor-embeddings-rag-gemini.md), [ADR-006](../02-decisiones-y-pendientes.md#adr-006--embeddings-locales-no-por-api), [ADR-004](../02-decisiones-y-pendientes.md).
- Implementación existente: `V28__tutor_conversations_and_rag.sql`, `provider-onnx-local`, `RagBenchmarkService` (`V77__rag_benchmark_tables.sql`).
- Evidencia de selección de embeddings y modos de fallo: Bhavsar, P. (Splunk), *Cómo elegir un modelo de incrustación para RAG*, 2026-09-14 (spike `04` §4.2.1 y §10.3; artículo de proveedor, se cita como referencia, no como medición propia).
- Brecha IR ≠ RAG y ajuste del recuperador: Open-RAG, *Retrieval-Augmented Generation with In-Context Relevance* (ICML) (spike `04` §9.2).
- Contexto largo y su degradación con la longitud: *Lost in the Middle* (2023), *RULER* (2024), *NoLiMa* (2025) y *context rot* (Chroma, 2025) (spike `04` §4.9).
- Estrategias de chunking por tipo de documento: Baigency, 2026-06-21 (spike `04` §6.1; referencia, no medición propia).

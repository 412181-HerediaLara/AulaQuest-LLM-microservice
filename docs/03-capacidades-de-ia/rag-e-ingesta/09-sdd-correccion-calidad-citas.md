# SDD — Corrección de calidad de citas RAG (rerank, MMR, idempotencia y contrato)

- **Rama:** `fix/rag-calidad-citas`
- **Servicio:** `llm-service` (Tema 07)
- **Estado:** implementado; gate completo pendiente por un flake ajeno a este cambio
  (`JevSocialModerationIT`, ver §5.1).
- **Documentos relacionados:** `docs/03-capacidades-de-ia/rag-e-ingesta/07-sdd-implementacion-ingesta-repositorio-github.md`,
  `08-sdd-correcciones-review-ingesta-repositorio.md`,
  `docs/contracts/llm-service.asyncapi.yaml`, `V145__rag_support_policy_calibrated_defaults.sql`.

> Este documento reemplaza la referencia "SDD 10, D13/D14/D11" que aparecía en el código:
> no existía un SDD 10 en el repositorio. Las reglas de selección y de citas quedan aquí.

---

## 1. Contexto y problema

La rama agrega extracción de prosa para citas, preferencia por prosa en la búsqueda vectorial,
deduplicación visual y una primera versión de re-ranking (léxico + prosa) y MMR. El review
detectó que la funcionalidad no queda consistente de punta a punta:

| # | Hallazgo | Impacto |
|---|---|---|
| F1 | `AgentMentionService.Citation` sumó `pageType` y `similarity`, pero `AgentMentionLogPort.Citation`, `JdbcAgentMentionLog`, `MentionReplay` y `AgentMentionService.entry` siguen con 5 campos. | El replay de una mención devuelve un `Response` distinto al original: rompe la idempotencia por `message_id` (`AgentMentionIdempotencyTest.twoConcurrentRequestsConsumeOnce` en rojo) y el evento republicado pierde los campos nuevos. |
| F2 | `RagReranker`, `MaximalMarginalRelevanceSelector` y `effectiveMinScore()` solo se usan en `RagQueryService.queryCohortContext`. | El camino productivo (tutor, chat RAG y agente) usa `TutorRagContextService` → `retrieveCohortContext`, que no aplica rerank ni MMR. La mejora no llega a producción. |
| F3 | MMR recibe una lista ya recortada a `topK` y pide `targetK`. | Solo reordena; no puede diversificar. |
| F4 | El umbral de la política (`0.818`, calibrado sobre coseno crudo en `V145`) se aplicaba a un score **re-rankeado** con hasta `+0.12`. | La puerta real bajaba a ~0.70 y difería de la del tutor, que aplica 0.818 sobre el score crudo. |
| F5 | El evento `AGENT_MENTION_RESOLVED` emite `page_type` y `similarity` sin declararlos en `llm-service.asyncapi.yaml`. | Deriva de contrato asíncrono (AGENTS.md §3) y sin test de serialización. |
| F6 | `ChunkSanitizer.isFigureWithoutText` compara longitud total contra 80, después de descartar por `min-size` (default 100). | Regla inalcanzable con la configuración de fábrica; el test solo pasaba con `minSize = 10`. |
| F7 | El `ORDER BY` final del SQL no tenía desempate determinístico. | Orden no reproducible entre ejecuciones para fragmentos con igual score. |
| F8 | `md5(content)` se calcula por fila en cada consulta. | Costo evitable; se documenta como deuda (requiere cambio de esquema para resolverse). |
| F9 | `@Autowired(required = false)` sobre un parámetro de constructor no expresa opcionalidad real. | Intención engañosa; se elimina el parámetro en lugar de simularlo. |
| F10 | Tests de relleno de cobertura (reflexión sobre constructor privado) y nombres calificados inline. | Ruido y deuda de estilo. |

---

## 2. Decisiones de diseño

**D1 — El score publicado es el score vectorial crudo.** El re-ranking ordena, no reescribe
`similarityScore()`. Así el umbral calibrado de la política, el valor de `similarity` del evento
y la comparación de `SupportPolicy.evaluate` hablan de la misma magnitud. El score de ranking
(similitud + cobertura léxica + bonus de prosa) no se recorta a 1.0: el recorte invertía el orden
justo entre los candidatos de mayor similitud y borraba el boost léxico.

**D2 — Un solo pipeline de selección.** `RagQueryService` expone la recuperación rankeada y
`TutorRagContextService` la usa para el tutor, el chat RAG y las menciones. `queryCohortContext`
(fallback del agente cuando no hay `TutorRagContextPort`) usa el mismo pipeline con el umbral
propio configurado (`llm.rag.min-score-threshold`, default 0.30) y `minChunks = 1`.

**D3 — Sobre-recuperación acotada.** Para que MMR tenga de dónde elegir se piden
`min(50, max(topK, 3 × topK))` candidatos al almacén vectorial y luego se selecciona `topK`.
Constantes en `RagQueryService` (`RERANK_OVERFETCH_FACTOR = 3`, `MAX_RERANK_CANDIDATES = 50`);
si el equipo quiere hacerlo configurable se promueve a `@ConfigurationProperties` en otra HU.

**D4 — Orden de la selección.**
1. recuperar candidatos (sobre-recuperando);
2. ordenar con `RagReranker` (score de ranking = similitud + 0.10 × cobertura léxica + 0.02 si es prosa);
3. filtrar por `similarityScore() >= policy.minScore()` (score crudo);
4. aplicar MMR (`lambda = 0.75`) usando **el mismo score de ranking** del paso 2 y quedarse con
   `policy.topK()`.
`SupportPolicy.evaluate` sigue siendo la única autoridad de abstención (`minChunks`) y de orden
final dentro de la tolerancia de 0.02. Si MMR usara la similitud cruda, descartaría la preferencia
léxica que el reranker acaba de aplicar (el reranker quedaría decorativo).

**D5 — Idempotencia con citas enriquecidas.** `pageType` y `similarity` se persisten junto con la
cita en el JSONB `llm.agent_mentions.citations` (sin DDL) y se reconstruyen en el replay. El
`Response` es idéntico entre el primer procesamiento y el replay, y el evento republicado conserva
los campos. Filas históricas sin las claves nuevas se leen con `null` (compatibilidad hacia atrás).

**D6 — Contrato asíncrono aditivo y explícito.** `page_type` y `similarity` se declaran como
propiedades opcionales (`[string,'null']`, `[number,'null']`) en la cita de
`AgentMentionResolvedPayload` dentro de `llm-service.asyncapi.yaml`. Un consumidor antiguo los
ignora; no cambia `status` ni ningún campo requerido. Se agrega test de serialización que fija el
wire name (`page_type`) y la omisión cuando son `null`.

**D7 — Figuras: se conservan; tablas: cuentan caracteres alfanuméricos.** La regla de "figura sin
prosa" se retira. En la práctica solo se clasifican como `FIGURE` los chunks de materiales de
imagen sueltos, donde el caption es la única evidencia citable: descartarlo dejaría al documento
sin contenido. En PDF, las figuras embebidas no llegan a `ChunkSanitizer` con `pageType = FIGURE`,
así que la regla tampoco tenía un punto de aplicación seguro. Las tablas siguen descartándose
cuando no alcanzan `MIN_TABLE_PROSE_CHARS = 200` caracteres **alfanuméricos** en líneas no
tabulares: contar solo letras descartaba tablas numéricas legítimas (por ejemplo, 40 filas de
notas o años). Se conserva la métrica `llm.rag.ingestion.table.without.prose`.

**D8 — Orden determinístico en SQL.** Se agrega `chunk_index` e `id` como desempate final. Los
empates de similitud entre documentos distintos siguen sin ser parte del contrato (el IT lo
documenta), pero el orden deja de depender del plan físico.

---

## 3. Diseño técnico

### 3.1 Recuperación (`RagQueryService`)

```
rankedCohortContext(cohort, query, policy, excludeSuspect, allowedDocuments)
  ├─ retrieve(... candidateLimit(policy.topK()) ...)     // sin umbral
  ├─ RagReranker.rerank(candidates, query)               // solo ordena
  ├─ filter(c.similarityScore() >= policy.minScore())    // score crudo
  └─ MaximalMarginalRelevanceSelector.select(
         ..., policy.topK(),
         c -> RagReranker.relevanceScore(c, query))      // mismo score que ordenó
```

`RagReranker` conserva la firma pública y el orden esperado; ya no devuelve copias con
`conSimilitud(...)` y su score de ranking no se recorta. `relevanceScore` es la superficie que
comparte con MMR para que la selección no vuelva a la similitud cruda.

### 3.2 Contexto del tutor (`TutorRagContextService`)

`contextFor(...)` y `contextFor(cohort, section, question)` llaman a las variantes rankeadas y
mantienen `SupportPolicy.evaluate(...)` como gate final. No se toca la firma del puerto
`TutorRagContextPort`.

### 3.3 Idempotencia (`AgentMentionLogPort` / `JdbcAgentMentionLog` / `MentionReplay`)

`AgentMentionLogPort.Citation` pasa a `(documentId, documentName, pageNumber, chunkIndex, excerpt,
pageType, similarity)` con constructor de 5 argumentos para compatibilidad. El adaptador JDBC lo
serializa a JSONB sin cambios de esquema. `MentionReplay` y `AgentMentionService.entry` copian los
siete campos.

### 3.4 Limpieza de fragmentos (`ChunkSanitizer`)

`Sanitization` y `TextChunker.ChunkingResult` informan solo `discardedTableWithoutProse`.
`RagIngestionService` y `RagVisualIndexer` publican esa métrica. El fallback de página vacía no
reinserta lo que se descartó por tabla.

### 3.5 Búsqueda vectorial (`PgVectorStoreAdapter`)

`ORDER BY band asc, (page_type in (...)) asc, similarity desc, chunk_index asc, id asc`.
La deduplicación por `(document_id, page_number, md5(content))` se mantiene; su costo se documenta
como deuda (F8).

### 3.6 Contrato (`llm-service.asyncapi.yaml`)

Cita de `AgentMentionResolvedEvent`:

```yaml
page_type: { type: [string, 'null'], description: '...' }
similarity: { type: [number, 'null'], minimum: -1, maximum: 1, description: '...' }
```

---

## 4. Archivos afectados

**Producción**
- `app/src/main/java/.../domain/rag/RagReranker.java`
- `app/src/main/java/.../application/service/agent/RagQueryService.java`
- `app/src/main/java/.../application/service/TutorRagContextService.java`
- `app/src/main/java/.../application/port/out/AgentMentionLogPort.java`
- `app/src/main/java/.../adapter/out/persistence/JdbcAgentMentionLog.java` (sin cambios de SQL)
- `app/src/main/java/.../application/service/agent/MentionReplay.java`
- `app/src/main/java/.../application/service/agent/AgentMentionService.java`
- `app/src/main/java/.../domain/rag/ChunkSanitizer.java`
- `app/src/main/java/.../domain/rag/TextChunker.java`
- `app/src/main/java/.../application/service/RagMetrics.java`
- `app/src/main/java/.../application/service/RagIngestionService.java`
- `app/src/main/java/.../application/service/RagVisualIndexer.java`
- `app/src/main/java/.../adapter/out/persistence/PgVectorStoreAdapter.java`

**Contrato y documentación**
- `docs/contracts/llm-service.asyncapi.yaml`
- este SDD

**Tests**
- `RagRerankerTest`, `MaximalMarginalRelevanceSelectorTest`, `RagQueryServiceTest`,
  `TutorRagContextServiceTest`, `ChunkSanitizerTest`, `TextChunkerTest`,
  `AgentCitationBuilderTest`, `AgentMentionListenerTest` (serialización),
  `AgentMentionIdempotencyTest`.

---

## 5. Plan de pruebas

| Caso | Nivel | Qué fija |
|---|---|---|
| Replay devuelve el mismo `Response` (incluye `page_type`/`similarity`) | unitario | D5/F1 |
| JSONB histórico de 5 campos se lee con `null` en los nuevos | unitario/IT | D5 |
| `RagReranker` reordena y **no** cambia `similarityScore` | unitario | D1 |
| `queryCohortContext` sobre-recupera (`3×`) y devuelve `topK` | unitario | D3 |
| `TutorRagContextService` usa la recuperación rankeada y respeta `minScore/topK/minChunks` | unitario | D2/D4 |
| Un fragmento con mejor cobertura léxica gana a otro de mayor similitud (rerank + MMR) | unitario | D1/D4 |
| Una tabla de 40 filas numéricas se conserva; una tabla de ceros sin prosa se descarta | unitario | D7 |
| Un caption corto de figura se conserva con su `pageType` | unitario | D7 |
| Serialización del evento: `page_type` en snake_case, omitido si es `null` | unitario | D6 |
| `PgVectorStoreAdapter` deduplica y ordena con desempate estable | IT | D8 |

**Gate:** `git diff --check`, `./mvnw clean compile`, `./mvnw verify`, `./mvnw jacoco:report`,
`checkstyle:check`, `pmd:check`. Cobertura `domain.rag` ≥ 97 %, `domain` ≥ 90 %.

### 5.1 Resultados de la implementación (2026-10-29)

| Control | Resultado |
|---|---|
| `./mvnw -o -pl app test-compile` | OK |
| `./mvnw -o -pl app test` (suite unitaria completa) | 9177 tests, 0 fallos, 15 skip |
| Tests unitarios focalizados (11 clases) | 333 tests, 0 fallos |
| IT focalizados: `AgentMentionIdempotencyIT`, `TutorRagIT`, `PgVectorStoreAdapterIT` | 46 tests, 0 fallos |
| `checkstyle:check` | 0 violaciones |
| `pmd:check` | OK |
| `jacoco:report` (solo unitarios) | `domain.rag` 97.98 %, `domain` 92.28 % |
| `git diff --check` | OK |
| `./mvnw verify` completo | **no ejecutado de punta a punta** en esta pasada: se corrieron sus componentes por separado (unitarios, IT focalizados, Checkstyle, PMD y JaCoCo). En la pasada anterior falló en `JevSocialModerationIT.ac11_jevCategoriesPassThroughJevSeverityMap` (esperaba `MEDIUM`, obtuvo `HIGH`); el mismo IT pasa aislado (14/14) y no toca RAG, citas ni moderación. Se reporta como flake de orden preexistente, fuera del alcance de este SDD. |

> El gate completo (`verify`) queda pendiente de una corrida limpia cuando el flake ajeno a
> este cambio esté resuelto o se confirme como intermitente.

---

## 6. Criterios de aceptación

1. `AgentMentionIdempotencyTest` y la suite unitaria completa en verde.
2. El tutor, el chat RAG y las menciones aplican rerank + MMR sobre candidatos sobre-recuperados.
3. El umbral de la política se compara contra el score vectorial crudo en todos los caminos.
4. `AGENT_MENTION_RESOLVED` conserva `page_type` y `similarity` también en replay y están
   declarados en AsyncAPI, con test de serialización.
5. Las tablas sin prosa se descartan con métrica y las tablas numéricas con contenido se conservan;
   las figuras se conservan con su caption y su referencia de imagen.
6. Checkstyle, PMD y cobertura pasan sin tocar reglas ni umbrales.

---

## 7. Riesgos y deuda

- **Costo de la sobre-recuperación:** 3× filas vectoriales por consulta (acotado a 50). Si aparece
  latencia, se baja el factor o se hace configurable.
- **Deduplicación con `md5(content)` en SQL:** se mantiene; moverla a ingesta exige una columna
  nueva (migración) y aprobación explícita, fuera de este alcance.
- **Tres implementaciones de "prosa primero":** SQL (bandas), `SupportPolicy` (tolerancia) y
  `RagReranker` (bonus). Se mantienen porque operan en fases distintas; queda anotado para
  unificarlas si divergen.
- **`CodeBlocks` con fence sin cerrar:** descarta el resto de la página. Se documenta como
  limitación conocida; requiere decisión de producto antes de cambiarlo.
- **Figuras sin filtro de prosa:** si en el futuro se indexan figuras embebidas como `FIGURE` con
  texto circundante, hace falta una regla distinta de la de tablas y una calibración de producto
  antes de descartar captions.

---

## 8. Correcciones posteriores al code review (2026-10-29)

| Hallazgo | Corrección |
|---|---|
| **B1** MMR elegía por similitud cruda y el clamp a 1.0 borraba el boost | MMR acepta una función de relevancia y `RagQueryService` le pasa `RagReranker.relevanceScore`; se quitó el clamp. Tests: selección con fragmento léxico de menor similitud y boost con similitudes altas. |
| **B2** la prosa de tablas contaba solo letras y descartaba tablas numéricas | `ChunkSanitizer` vuelve a contar caracteres alfanuméricos para tablas; test de 40 filas numéricas. |
| **I1** figuras sin prosa: umbral sin calibrar y regla inalcanzable | Se retira la regla: los materiales de imagen perderían su única evidencia. Documentado en D7 y en riesgos. |
| **I2** AsyncAPI sin bump ni historial | AsyncAPI `9.19.0` con entrada de historial; el test de contrato fija `page_type`/`similarity` como opcionales en el evento; nota en `COBERTURA-DE-CONTRATOS.md`; HTTP no los expone. |
| **I3** faltaban tests de selección, tabla numérica, JSONB histórico y borde de figuras | Se agregaron los tests de rerank/MMR, tabla numérica, JSONB de 5 campos y caption de figura. |
| Menores | Constantes de sobre-recuperación de paquete en `RagQueryService` (`3×`); `retrieveCohortContext*` documentado como API de bajo nivel; Javadoc descriptivo en payloads y servicios; `ArrayList` importado en `RagVisualIndexer`; guardas `Objects.requireNonNull` de `policy` y `Objects.equals` de `documentId`. |

**Revisión 2026-10-30.** `StructuralNoiseFilter.isCover` descartaba el enunciado de un trabajo práctico
en la página 1: las consignas en viñetas no cuentan como oraciones, y un año o "trabajo práctico"
alcanzaba para marcarlo como portada, tanto en la ingesta como al recuperar. Ahora una portada,
además de no tener prosa, no puede tener dos o más ítems de lista ni más de 30 palabras
informativas. Tests: enunciado de TP con fecha y viñetas, y página 1 larga sin puntuación.

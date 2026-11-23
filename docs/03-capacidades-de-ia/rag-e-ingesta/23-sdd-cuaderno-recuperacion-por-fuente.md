# SDD 23 — Cuaderno del alumno: que cada fuente elegida llegue al modelo

> **Tipo de documento:** Specification-Driven Development (SDD) — especificación, diseño y plan de implementación.
> **Objeto:** Cuando el alumno elige varias fuentes en «Mi cuaderno» y pregunta por temas que están en
> fuentes distintas, el modelo tiene que recibir fragmentos de **cada** fuente que tenga algo
> pertinente, y un resumen que las fuentes cubren solo en parte tiene que resumir lo que sí cubren, en
> vez de rechazar todo el pedido.
> **Continúa:** [SDD 18](18-sdd-cuaderno-del-alumno.md), [SDD 19](19-sdd-cuaderno-profesor-y-estudio.md),
> [SDD 22](22-sdd-cuaderno-resumen-pdf.md) y el re-ranking de [SDD 09](09-sdd-correccion-calidad-citas.md).
> **Rama de trabajo propuesta:** `fix/cuaderno-recuperacion-por-fuente` → PR contra `develop`.
> **Fecha:** 2026-11-23.
> **Estado:** **En implementación** (2026-11-23) en `fix/cuaderno-recuperacion-por-fuente`. Q1–Q3
> respondidas en §7. Diferencias de la implementación con el diseño original, en §4.3.
> **Regla de oro:** No hay DDL, migraciones Flyway, dependencias nuevas ni cambios de esquema
> OpenAPI/AsyncAPI. Solo cambian la recuperación del cuaderno, el texto del prompt del cuaderno y la
> configuración (propiedades nuevas con valores por defecto).

---

## Índice

1. [Punto de partida](#1-punto-de-partida)
2. [Alcance y criterios de aceptación](#2-alcance-y-criterios-de-aceptación)
3. [Decisiones](#3-decisiones)
4. [Diseño](#4-diseño)
5. [Plan de implementación](#5-plan-de-implementación)
6. [Casos borde](#6-casos-borde)
7. [Fuera de alcance y preguntas abiertas](#7-fuera-de-alcance-y-preguntas-abiertas)
8. [Trazabilidad AC ↔ unidades ↔ pruebas](#8-trazabilidad-ac--unidades--pruebas)
9. [Validación y gates de calidad](#9-validación-y-gates-de-calidad)

---

## 1. Punto de partida

### 1.1. Incidente (2026-11-23, servidor compartido)

En el curso **Programación V – 2026** (`course_cohort_id = 1c07cc86-2beb-493e-b134-a24ab1823cc0`),
desde *alumno 1*, conversación nueva, con dos fuentes del curso elegidas:

- `TUP_4C_PIV_BE_TEO_U4_Observability.pdf` (`ccf42e55-…`, 95 chunks)
- `TUP_PIV_FE_TEO_U1_ARQUITECTURA_DESPLIEGUE.pdf` (`09cb12d8-…`, 169 chunks: 70 de prosa, 59 `TABLE`, 40 `DIAGRAM`)

> **Alumno:** haceme un resumen sobre Observabilidad y Arquitectura de Despliegue
>
> **Cuaderno:** Los materiales que has seleccionado cubren la observabilidad en detalle, pero no
> incluyen información sobre "Arquitectura de Despliegue". […] ¿Te gustaría que te ayude con un
> resumen de la observabilidad según las fuentes que tienes? *(Esto no sale de las fuentes que
> elegiste: probá con otra fuente que lo cubra.)*

Registro en `llm-service` (request `28948703-851d-47bd-9a5f-5745da06e4b2`, 18:32:16 UTC):
`POST …/agent/notebook/messages -> 200 (2605 ms)` y `Chat del agente respondido como COURSE_TOPIC`.
No hubo errores, timeouts ni breaker abierto en ese turno.

### 1.2. Lo que se descartó

| Hipótesis | Verificación | Resultado |
|---|---|---|
| La fuente de Despliegue no está indexada | `rag_documents` / `rag_chunks` en el server | Activa, 169/169 chunks con embedding |
| Modelo de embeddings distinto entre fuentes | `rag_chunks.embedding_model` | Ambas `onnx-local:multilingual-e5-base` |
| La fuente no llegó a la consulta | Réplica de la búsqueda vectorial (§1.3) | Llegó: 11 de los 24 candidatos son de Despliegue |

### 1.3. Réplica de la recuperación

Se vectorizó la pregunta con el mismo modelo (`query: ` + texto, mean pooling, normalizado) y se
corrió la misma búsqueda contra la base del server. Después se replicó `RagReranker` (similitud
+ 0,10 × cobertura léxica + 0,02 si es prosa) y el corte de `rag_support_settings`
(`top_k = 8`, `min_score = 0.818`, `min_chunks = 2`).

| Etapa | Observability | Arquitectura de Despliegue |
|---|---|---|
| Top‑24 vectorial (`candidateLimit = max(8×3, 10)`) | 13 | 11 |
| Top‑8 tras re-ranking y corte | 5, **todos prosa** | 3, **todos `TABLE`/`DIAGRAM`** (tabla de Nginx p. 30, figuras p. 21 y p. 30) |
| Primer chunk de **prosa** de la fuente | puesto 4 | puesto **24** (0,8375). «El despliegue en el ciclo de vida…» queda en el 26 |

El modelo recibió una fuente explicada en prosa y la otra solo en fragmentos sueltos de tablas y
figuras. Con eso concluyó que la segunda «no cubre» el tema.

### 1.4. Causas (verificadas en el código)

1. **Un único top‑K global** (`NotebookRetrieval.retrieve`). Se piden `max(topK × 3, 10)` candidatos
   al conjunto de fuentes elegidas y se cortan los `topK` mejores. No hay cupo por fuente. Si un
   pedido mezcla dos temas, la fuente que más se parece al embedding de la frase completa se lleva
   casi todo el presupuesto. Con `top_k = 8`, un resumen de dos PDF se arma con 8 fragmentos.
2. **El re-ranking favorece a la fuente que ya domina.** La bonificación de prosa y la cobertura
   léxica (que cuenta también «haceme», «un», «resumen», «sobre», «de», «y») empujan arriba la prosa
   de Observability. De Despliegue sobreviven una tabla que dice literalmente «En resumen…» y dos
   figuras.
3. **Para un resumen la respuesta es todo o nada** (`AgentPromptBuilder.NOTEBOOK_SYSTEM_PROMPT`):
   *«[RESUMEN] si te pide un resumen de un tema […]; si las fuentes no cubren el tema, usá
   [TEMA_DEL_CURSO]»*. No contempla un pedido con varios temas cubiertos en parte, aunque `[MATERIAL]`
   sí dice «si cubren solo una parte, decí qué parte cubren y cuál no» y el plan del resumen
   (SDD 22) ya tiene `uncovered` por sección. Con `[TEMA_DEL_CURSO]`, `AgentReply.publishable`
   agrega el aviso a **toda** la respuesta, incluida la parte que sí estaba cubierta.
4. **Sin respaldo, el chat recorta a 3 fragmentos cercanos** (`AgentChatService.NEARBY_MAX = 3`),
   ordenados solo por similitud. Con varias fuentes, esos 3 pueden ser todos de la misma.
5. **No hay rastro diagnóstico.** El log no dice cuántos fragmentos aportó cada fuente ni si hubo
   respaldo. Para este diagnóstico hubo que replicar la búsqueda a mano.

### 1.5. Réplica con el diseño (2026-11-23)

Misma pregunta y mismo vector, ahora con candidatos = top‑24 global ∪ top‑12 de cada fuente (25 sin
repetidos) y la selección de §4.2. El filtro de ruido no se simuló: tablas y figuras lo pasan
siempre, y los dos fragmentos de prosa de Despliegue son texto narrativo.

| Variante | Fragmentos de Despliegue en la evidencia |
|---|---|
| `develop` (top‑8 global) | tabla p. 30, figura p. 21, figura p. 30 |
| Cupo por fuente **sin** prosa primero | igual que `develop`: el cupo ya se cumplía con la tabla y las figuras |
| Cupo por fuente **con prosa primero** (diseño final) | tabla p. 30 + **prosa p. 21** («El despliegue en el ciclo de vida del software…») + **prosa p. 30** («…Shadow Deployment…») |

Dos conclusiones cambiaron el diseño. Un cupo que solo cuenta fragmentos no alcanza: dentro del cupo
tiene que ir primero la prosa (AC2). Y la prosa de p. 21 entra solo gracias a la búsqueda por fuente
con 12 candidatos (Q3).

---

## 2. Alcance y criterios de aceptación

**Alcance:** recuperación del cuaderno (`NotebookRetrieval` y sus dos búsquedas: material del curso
y fuentes propias), el prompt estricto del cuaderno y su log. El chat del curso (burbuja del agente
sin cuaderno), las menciones y la corrección de preguntas abiertas **no cambian**.

| AC | Criterio |
|---|---|
| AC1 | Si el alumno elige N fuentes y cada una tiene al menos un fragmento con similitud ≥ `min_score`, la evidencia que llega al modelo trae al menos `min(floor, disponibles)` fragmentos de **cada** una (`floor` configurable, 2 por defecto), mientras entren en el presupuesto (AC3). |
| AC2 | Dentro del cupo de una fuente se prefiere su prosa a sus tablas y figuras con el mismo criterio de `RagReranker`. En el caso del incidente, al menos un fragmento de prosa de Despliegue llega al modelo. |
| AC3 | El presupuesto de evidencia es `min(max_evidence, max(top_k, floor × fuentes_con_material))`, con `max_evidence` configurable (16 por defecto). Con una sola fuente elegida, el resultado es **idéntico** al actual. |
| AC4 | El umbral no se relaja: ningún fragmento con similitud < `min_score` entra como evidencia por el cupo. Una fuente sin fragmentos sobre el umbral no recibe cupo. |
| AC5 | Sin respaldo suficiente, los fragmentos cercanos se intercalan por fuente (uno de cada fuente por vuelta), así los primeros `NEARBY_MAX` representan a fuentes distintas. |
| AC6 | Si el alumno pide un resumen de varios temas y las fuentes cubren solo algunos, el modelo responde `[RESUMEN]` con lo cubierto, dice en el texto cuál no aparece y lo marca en el plan con `uncovered: true`. `[TEMA_DEL_CURSO]` queda para cuando no cubren ninguno. |
| AC7 | Cada turno del cuaderno deja una línea `INFO` con candidatos, evidencia, cercanos, respaldo y la cantidad por fuente (solo ids y conteos, nunca contenido), con `X-Request-Id`/`traceparent` del MDC. |
| AC8 | Reproducción del incidente (§9.2): misma pregunta y mismas fuentes en el server → respuesta `[RESUMEN]` sin el aviso de «no sale de las fuentes», con citas de los dos PDF. |
| AC9 | Sin regresión: los tests existentes de `NotebookRetrieval*`, `AgentChatService*`, `AgentReply*` y `AgentPromptBuilder*` siguen en verde. Los que fijan el texto del prompt se actualizan solo en la frase cambiada (D4). |

---

## 3. Decisiones

| # | Decisión | Por qué |
|---|---|---|
| D1 | **Cupo mínimo por fuente** sobre lo que ya pasó el umbral, en vez de un top‑K independiente por fuente sin control. Primero se reparte `floor` por fuente con material y el resto se completa por orden de re-ranking. | Arregla el caso sin cambiar qué cuenta como evidencia (AC4). Con una sola fuente no cambia nada (AC3). |
| D2 | **Candidatos por fuente**: además del top global, se piden los `per_source_candidates` (12 por defecto) mejores de **cada** fuente elegida, reutilizando las consultas que ya existen con una sola fuente permitida. Solo cuando hay más de una fuente en el corpus. | El top‑24 global puede no traer nada de una fuente (aquí la prosa de Despliegue estaba en el puesto 24). Reutilizar las consultas evita SQL nuevo y conserva todos los filtros (cohorte, activos, disponibilidad, modelo, sospechosos). Son a lo sumo tantas consultas como fuentes elegidas, cada una sobre un solo documento (§4.3). |
| D3 | **El embedding de la pregunta se calcula una vez por corpus**, como hoy. La búsqueda por fuente reutiliza el vector y no vuelve a llamar al proveedor. | No suma costo ni latencia de embeddings. |
| D4 | **Resumen parcial** en el prompt del cuaderno (texto en §4.4). | El plan ya admite `uncovered` (SDD 22) y `[MATERIAL]` ya tiene la regla de cobertura parcial: se alinea `[RESUMEN]` con ella. |
| D5 | La selección es una **función pura de dominio** (`SourceBalancedSelection` en `domain/rag`), sin Spring. | Regla del agregado de recuperación, testeable sin infraestructura (AGENTS.md §4.B.5). |
| D6 | **Configuración nueva** bajo `llm.agent.notebook.retrieval.*`: `per-source-floor` (2), `per-source-candidates` (12), `max-evidence` (16). `rag_support_settings` sigue mandando sobre `min_score`, `top_k` y `min_chunks`. | Ajustable por entorno sin tocar la tabla de soporte (que comparten otros flujos) ni migrar. |
| D7 | `RagReranker` **no se toca** en este SDD (ver Q1). | Lo usan el tutor, las menciones y la corrección de preguntas abiertas. Cambiar la cobertura léxica exige correr el benchmark RAG (SDD 09) aparte. |

---

## 4. Diseño

### 4.1. Flujo nuevo de `NotebookRetrieval.retrieve`

```
pregunta ─► embedding (1 vez por corpus, como hoy)
          ├─► curso:  top global  max(topK×3, 10)   ┐
          │           + top por fuente (per_source_candidates)  ├─► unión sin duplicados (id)
          └─► propias: top global + top por fuente   ┘
                     │
                     ▼
          StructuralNoiseFilter  ─►  RagReranker.rerank (sin cambios)
                     │
                     ▼
          SourceBalancedSelection.select(reranked, policy, cfg)
                     │
          ┌──────────┴───────────┐
       Supported              Insufficient
       evidence = selección   nearby = intercalado por fuente
                     │
                     ▼
          LOG INFO notebook.retrieval (AC7)
```

### 4.2. `SourceBalancedSelection` (dominio)

Entrada: `reranked` (ya ordenada), `SupportPolicy policy`, `floor`, `maxEvidence`.
La fuente de un fragmento es `DocumentChunk.documentId()`, que vale tanto para el curso como para
las fuentes propias.

1. `eligible` = `reranked` con `similarityScore ≥ policy.minScore()` (sin cortar en `topK`).
2. `covered` = fuentes con al menos un elegible, ordenadas por la posición de su mejor fragmento.
3. `budget = min(maxEvidence, max(policy.topK(), floor × |covered|))`, solo cuando hay más de una fuente
   con material.
4. **Vueltas de cupo:** los elegibles de cada fuente se ordenan con la prosa primero (mismo
   `SupportPolicy.pageTypeRank` que usa el desempate) y, dentro de cada grupo, por re-ranking. Para
   `r = 1..floor`, para cada fuente de `covered` en orden, se toma su siguiente fragmento en ese orden, mientras `size < budget`. Si `floor × |covered| > maxEvidence`, las
   fuentes con mejor fragmento reciben su cupo primero.
5. **Relleno:** se agregan los elegibles restantes en orden de `reranked` hasta `budget`.
6. **Orden final:** el que devuelve `SupportPolicy.orderWithinTolerance` al evaluar la selección:
   similitud descendente y, dentro de la banda de tolerancia de 0,02, la prosa antes que tablas y
   figuras (SDD 09, D9). No es el orden estable de `reranked`.
7. **Respaldo:** `new SupportPolicy(minScore, budget, minChunks).evaluate(seleccion)`. Con
   `size ≤ budget`, `evaluate` no recorta nada. Hay que **evitar** `policy.evaluate(...)` con el
   `topK` original, porque `orderWithinTolerance(...).limit(topK)` descartaría el cupo.
8. **Cercanos (sin respaldo):** los fragmentos (sobre y bajo el umbral, sin `NaN`) se agrupan por
   fuente, cada grupo ordenado por similitud, y se intercalan uno por fuente por vuelta (AC5).

Con una sola fuente con material (`|covered| ≤ 1`) no hay reparto y los pasos 4–5 no se aplican:
se cortan los `eligible` en `policy.topK()`, igual que el camino anterior (AC3). Hace falta el corte
explícito: si el cupo corriera igual, la prosa de más abajo —pero sobre `minScore`— entraría por el
cupo y desplazaría a un fragmento mejor rankeado (en el incidente, prosa en el puesto 24 con
similitud 0,8375 sobre un umbral de 0,818). La equivalencia se fija con un test de una sola fuente
**mixta**, con tablas en el top‑K y prosa por debajo pero sobre el umbral.

### 4.3. Búsqueda por fuente

- `RagQueryService` suma `retrieveCohortContextBalanced(cohortId, question, topK, perDocument,
  excludeSuspects, allowedDocuments)`. Aplica el mismo guard, los mismos documentos activos y
  vectoriza **una** vez. Hace la búsqueda global y, si hay más de un documento autorizado, una
  búsqueda por documento (`searchTopK*` con `List.of(doc)` y `perDocument`). Devuelve la unión sin
  repetidos (por id), ordenada por similitud. La resolución de documentos y el embedding se movieron
  a un `scope(...)` privado que comparten `retrieve` y el nuevo método.
- Fuentes propias: `NotebookRetrieval` ya tiene el vector. Si hay más de una fuente propia elegida,
  repite `NotebookChunkSearchPort.search` con `allowedSources = Set.of(fuente)` y
  `topK = per_source_candidates`.
- **Diferencia con la primera versión del diseño:** se descartó una consulta nueva con
  `row_number() over (partition by …)`. La consulta actual ya filtra en un CTE `MATERIALIZED` por
  los documentos pedidos, así que una búsqueda por documento escanea solo ese documento y no hace
  falta SQL nuevo ni cambiar `VectorStorePort` ni `NotebookChunkSearchPort`. El costo es a lo sumo
  una consulta extra por fuente elegida (lineal en la cantidad de fuentes del turno): el log de AC7
  —`candidatos`, `presupuesto` y `porFuente`— es el punto de vigilancia, y si muestra latencia con
  muchas fuentes la consulta particionada queda como optimización.

### 4.4. Prompt del cuaderno (D4)

En `AgentPromptBuilder.NOTEBOOK_SYSTEM_PROMPT`, la frase de `[RESUMEN]`

> «…de no más de N caracteres; si las fuentes no cubren el tema, usá [TEMA_DEL_CURSO].»

pasa a

> «…de no más de N caracteres. Si pide varios temas y las fuentes cubren solo algunos, resumí los
> que cubren, decí en una línea cuál no aparece en las fuentes elegidas y marcá esa sección con
> uncovered: true en el plan; usá [TEMA_DEL_CURSO] solo si las fuentes no cubren ninguno.»

En `state(material, supported, strict)`, la rama estricta con material suma: «si responden una
parte, respondé esa parte con [MATERIAL] o [RESUMEN] y decí qué parte no cubren».

`AgentReply.parse/publishable` **no cambia**. El aviso se sigue agregando desde el código solo
cuando el modelo elige `[TEMA_DEL_CURSO]`.

### 4.5. Log (AC7)

Una línea `INFO` en `NotebookRetrieval`, sin contenido ni texto de la pregunta:

```
Cuaderno: recuperación cohort=<id> candidatos=<n> evidencia=<n> cercanos=<n> respaldo=<true|false>
  presupuesto=<n> porFuente={<documentId>:<n>,…}
```

### 4.6. Archivos que se tocan

| Capa | Archivo | Cambio |
|---|---|---|
| domain | `domain/rag/SourceBalancedSelection.java` (nuevo) | Algoritmo §4.2 |
| application | `application/service/notebook/NotebookRetrieval.java` | Candidatos por fuente, selección, log |
| application | `application/service/agent/RagQueryService.java` | `retrieveCohortContextBalanced` |
| application | `application/service/agent/AgentPromptBuilder.java` | Texto D4 |
| config | `application.yml` + `@Value` en el constructor de `NotebookRetrieval` | `llm.agent.notebook.retrieval.*` |

---

## 5. Plan de implementación

| Fase | Entrega | Pruebas |
|---|---|---|
| F1 | `SourceBalancedSelection` y sus tests (incluida la equivalencia con una fuente) | `SourceBalancedSelectionTest` |
| F2 | `RagQueryService.retrieveCohortContextBalanced` (un embedding, global + por documento) | `RagQueryServiceBalancedTest` |
| F3 | `NotebookRetrieval` con candidatos por fuente propia, selección, cercanos intercalados y log | `NotebookRetrievalTest`, `NotebookRetrievalIT` (dos casos nuevos, §9.1) |
| F4 | Prompt D4 | `AgentPromptBuilderTest`, `AgentChatNotebookGuardsTest` (resumen parcial → `[RESUMEN]` sin aviso, con plan y `uncovered`) |
| F5 | Gate completo (§9.3), despliegue en el server y reproducción del incidente (§9.2) | Evidencia en el PR |

Cada fase es un commit `fix(cuaderno): …`, en el orden F1 → F5.

---

## 6. Casos borde

| Caso | Comportamiento esperado |
|---|---|
| Una sola fuente elegida | Idéntico a hoy (AC3, test de equivalencia). |
| 10+ fuentes con material | El presupuesto tope es `max_evidence` (16). Las fuentes con mejor fragmento reciben cupo primero. |
| Una fuente sin nada sobre `min_score` | No recibe cupo (AC4). Puede aparecer entre los cercanos. El modelo la marca `uncovered` si el alumno la pidió. |
| Curso + fuentes propias mezcladas | El cupo es por `documentId`. Ambos corpus compiten igual. |
| Todas las fuentes bajo el umbral | `InsufficientSupport`. Cercanos intercalados y `[TEMA_DEL_CURSO]` como hoy. |
| Falla del embedding | Igual que hoy: `RagQueryService` devuelve vacío y se loguea `WARN`. Un rechazo económico se propaga. |
| Proveedor del chat caído (5xx/timeout) | Sin cambios. El turno falla con el `ProblemDetail` actual y libera la cuota (`TurnCharge.releasingOnFailure`). |
| Resumen siguiente (`<resumen_anterior>`) | `searchText` sigue anteponiendo el título del resumen anterior. El cupo por fuente aplica igual. |
| Fragmentos `instruction_suspect` | Se excluyen en la búsqueda por fuente igual que en la global. |

---

## 7. Fuera de alcance y preguntas abiertas

**Fuera de alcance**

- Chat del curso sin cuaderno (`ragContext.contextFor`) y menciones: tienen el mismo top‑K global,
  pero sus fuentes las fija el material visible y no la elección del alumno. Se evalúa aparte con
  evidencia propia.
- Descomponer la pregunta en subconsultas por tema (una consulta por «Observabilidad» y otra por
  «Arquitectura de Despliegue»). El cupo por fuente resuelve el incidente sin otra llamada de
  embedding por tema.
- Que `NotebookRetrieval` llame dos veces a embeddings cuando hay curso y propias a la vez. Ya pasa
  hoy y no lo agrava este cambio.

**Preguntas (respondidas el 2026-11-23)**

| # | Pregunta | Respuesta |
|---|---|---|
| Q1 | ¿La cobertura léxica de `RagReranker` debe ignorar *stopwords* y verbos de pedido («haceme», «resumen», «sobre»)? En el incidente hicieron ganar a una tabla que dice «En resumen…». | **Sí, pero en un SDD aparte y no en este PR.** `RagReranker` lo usan el tutor, las menciones y la corrección de preguntas abiertas, y cualquier cambio de orden se tiene que medir con el benchmark RAG (SDD 09) antes de tocarlo. Con el cupo por fuente el incidente ya se resuelve: la tabla de Nginx sigue entrando, pero ahora también entra la prosa de Despliegue. |
| Q2 | ¿Un pedido de resumen debería usar un presupuesto mayor que `top_k` (8)? | **No en este PR.** El cupo ya agranda la evidencia cuando hay varias fuentes (`floor × fuentes`, hasta 16), que es el caso que falló. Detectar «es un resumen» antes de llamar al modelo exige una heurística nueva sobre el texto del alumno. Primero se mide con el log de AC7: si los resúmenes de varias fuentes siguen saliendo cortos, se agrega `summary-max-evidence` con su propio SDD. |
| Q3 | ¿Valores por defecto `floor = 2`, `per_source_candidates = 6`, `max_evidence = 16`? | **Sí para `floor` y `max_evidence`; `per_source_candidates` sube a 12.** `floor = 2` coincide con `min_chunks` vigente: cada fuente aporta lo mínimo para que el modelo la considere respaldada. `per_source_candidates = 12` porque en el incidente la primera prosa de Despliegue era el **11.º** fragmento de esa fuente y «El despliegue en el ciclo de vida del software» el 12.º (26.º del top global, fuera del top‑24): con 6 la búsqueda por fuente no agregaba nada (comprobado con la réplica de §1.5). `max_evidence = 16` duplica como mucho el contexto actual, que con fragmentos de hasta ~1.000 caracteres entra holgado en el prompt. Son propiedades `LLM_NOTEBOOK_RETRIEVAL_*`, ajustables por entorno sin desplegar código. |

---

## 8. Trazabilidad AC ↔ unidades ↔ pruebas

| AC | Unidad | Prueba |
|---|---|---|
| AC1, AC3, AC4 | `SourceBalancedSelection` | `SourceBalancedSelectionTest`: dos fuentes con una dominante; una fuente (equivalencia); una fuente mixta con prosa debajo del top‑K; tope `max_evidence`; fuente bajo el umbral sin cupo |
| AC2 | `SourceBalancedSelection` + `RagReranker` | Fuente con prosa y tablas: el cupo toma la prosa |
| AC1, AC2 | `RagQueryService`, `NotebookRetrieval` | `RagQueryServiceBalancedTest`: la fuente B aparece aunque quede fuera del top global, con un solo embedding; `NotebookRetrievalTest`: búsqueda por fuente propia |
| AC1, AC3, AC5 | `NotebookRetrieval` | `NotebookRetrievalTest`: el caso del incidente, los cercanos intercalados y el log con `presupuesto`; `NotebookRetrievalIT`: una fuente mixta conserva el top‑K anterior |
| AC6 | `AgentPromptBuilder`, `AgentChatService` | `AgentPromptBuilderTest`: texto del prompt. `AgentChatNotebookGuardsTest`: modelo fake que responde `[RESUMEN]` parcial → sin aviso, citas de las dos fuentes y plan con `uncovered`; y sin cobertura alguna → `[TEMA_DEL_CURSO]` con el aviso. Que el modelo real obedezca el prompt solo se ve en el server (AC8) |
| AC7 | `NotebookRetrieval` | Test con appender de log: conteos por fuente y sin contenido |
| AC8 | — | Reproducción en el server (§9.2) |
| AC9 | — | `./mvnw verify` |

---

## 9. Validación y gates de calidad

### 9.1. IT del incidente

`NotebookRetrievalIT` (Postgres real, Flyway) suma dos casos con dos documentos del curso. Los
vectores se arman con la similitud exacta que se quiere frente a la pregunta y se indexan con el
proveedor y el modelo del embedding de la pregunta (que es el modelo activo del curso: con otro, la
búsqueda los filtra).

- Observability: 20 fragmentos de prosa con similitud 0,950 a 0,931.
- Despliegue: una tabla (0,80), un diagrama (0,79) y dos de prosa (0,75 y 0,74), todos por debajo
  del top global de 15 candidatos.

Casos: (1) con las dos fuentes elegidas la evidencia trae las dos, y los fragmentos de Despliegue
son sus dos de prosa y no la tabla ni el diagrama; (2) con solo Observability elegida, la evidencia
es exactamente el `top_k` de antes (5 fragmentos, páginas 1 a 5); (3) con una sola fuente mixta
—cinco tablas en el top‑K y dos de prosa por debajo pero sobre el umbral— la evidencia sigue siendo
el `top_k` de tablas y la prosa no entra por el cupo (AC3).

### 9.2. Reproducción en el server (antes y después)

1. **Réplica offline:** vectorizar la pregunta con `multilingual-e5-base` (prefijo `query: `) y
   repetir la réplica de §1.5 (top global ∪ top por fuente y la selección de §4.2) contra `rag_chunks` de los dos documentos del §1.1. Debe
   aparecer al menos un chunk de prosa de `09cb12d8-…` entre los seleccionados (hecho el 2026-11-23: aparecen dos).
2. **E2E**, con la imagen desplegada: *alumno 1*, Programación V – 2026, conversación nueva, las dos
   fuentes elegidas y «haceme un resumen sobre Observabilidad y Arquitectura de Despliegue».
   Resultado esperado:
   - 200 y `reply_kind = summary`, sin el aviso de «no sale de las fuentes».
   - Citas de los dos PDF.
   - La línea `Cuaderno: recuperación …` del log con conteo > 0 para ambos `documentId`.
3. **Errores:** misma pregunta con una sola fuente elegida (Observability). Resultado esperado:
   `[RESUMEN]` parcial con Despliegue marcado `uncovered`, o `[TEMA_DEL_CURSO]` si el modelo no
   encuentra nada. Un pedido vacío sigue en 400 y una caída del proveedor en el `ProblemDetail`
   5xx/409 actual.

### 9.3. Gate (AGENTS.md §6.D)

```bash
test -f .code_quality/checkstyle_rules.xml && test -f .code_quality/pmd_rules.xml
rg -n "maven-checkstyle-plugin|maven-pmd-plugin" pom.xml
git diff --check
~/.local/bin/tpi-limited ./mvnw clean compile
~/.local/bin/tpi-limited ./mvnw test -Dtest='SourceBalancedSelectionTest,NotebookRetrievalTest,RagQueryServiceTest,AgentPromptBuilderTest,AgentChatServiceTest,AgentChatNotebookGuardsTest'
~/.local/bin/tpi-limited ./mvnw verify
~/.local/bin/tpi-limited ./mvnw jacoco:report   # ≥ 90 %
```

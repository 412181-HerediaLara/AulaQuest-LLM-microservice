# G03 — Curso sin IA = cero LLM (2026-10-20)

**Fecha:** 2026-10-20 · **Problema:** `prob-curso-sin-ia-sin-llm` · **Feature:** `feature/curso-sin-ia-sin-llm`
· **Contratos:** Aditivos (OpenAPI 3.22.0, AsyncAPI 9.10.1) · **Migración:** `V163__rag_ingestion_job_deferred_no_ai.sql`

---

## 1. Contexto y regla de negocio

De acuerdo con `docs/03-capacidades-de-ia/09-modo-ia-por-curso.md`, la regla fundacional es:
**una cohorte sin IA no consume ningún modelo (de pago, local ni embeddings) en ningún dominio**:
tutor, @agente, RAG (consulta e ingesta), evaluador, generador, calibración de curso y moderación.

El modo se decide en cada llamada leyendo `ai_enabled` desde Courses (vía `CourseAiModePort` con
caché de 60 s). Si una cohorte pasa a `ai_enabled = false`, a partir de ese momento no se ejecuta
ninguna invocación a LLM en ningún flujo. Otros equipos no pueden forzar consumo ni cargar material
con embeddings en cursos sin IA.

---

## 2. Decisiones consolidadas (D1 a D6 y Clarifications)

| # | Decisión | Detalle |
|---|---|---|
| **D1** | `UNKNOWN` fail-closed | Si Courses no responde, da 404 o falla, se trata como **sin IA en todos los dominios**, revirtiendo la excepción previa de G03 en el evaluador (`EvaluationEngine.forCourse`). Ante la duda, cero gasto. |
| **D2** | Moderación determinista | En cursos sin IA, la moderación ejecuta **únicamente detectores deterministas** (`FallbackModerationPort`). Lo que no resuelven (`NONE`) se aprueba (`ALLOW deterministic`) y queda con marca interna en log y métrica para auditoría, sin cambio de esquema hacia `chat-service` (Clarification Q2). |
| **D3** | Ingesta de materiales diferida | Un evento `COURSE_MATERIAL_PUBLISHED` de cohorte sin IA no descarga ni indexa: el job queda `DEFERRED_NO_AI` (V163) y se publica `MATERIAL_INDEXED {chunk_count: 0}`. Al encenderse la IA, un worker reanuda la indexación sin emitir un segundo evento. |
| **D4** | Conservación sin consulta | Si se apaga la IA a mitad de camino, el índice RAG y el historial previo se conservan, pero no se consultan mientras la IA esté apagada. |
| **D5** | Migración Flyway V163 | Se actualiza el CHECK de `rag_ingestion_jobs.state` sumando `'DEFERRED_NO_AI'` más un índice parcial `WHERE state = 'DEFERRED_NO_AI'`. |
| **D6** | Cambios exclusivamente aditivos | Solo se modifica `llm-service`. Hacia otros equipos, los cambios de contrato son estrictamente aditivos (ningún campo renombrado ni eliminado). No se tocan repos externos ni frontend. |

---

## 3. Implementación por componente y dominio

### A. Guarda centralizada y Red de Seguridad del Gateway
1. **`CourseAiGuard` (application/service):** Componente central con métodos `requireAi(courseCohortId, domain)`
   (lanza `CourseAiDisabledException`) y `allows(courseCohortId)` (booleano).
2. **Red de seguridad en `GatewayExecutor`:** En `run` y `runTutor`, si la atribución del `Spec` (o `AiCallScope.current()`)
   pertenece a una cohorte sin IA, la llamada se corta antes del proveedor lanzando `CourseAiDisabledException`.
   Garantiza cero consumo aunque un llamador olvide invocar la guarda. Se controla con el flag
   `llm.course-ai.enforce` (por defecto `true`).
3. **Manejo HTTP en `ApiExceptionHandler`:** `CourseAiDisabledException` se mapea a **409 Conflict** (`application/problem+json`, RFC 7807)
   con `code: "AI_DISABLED"`, `error: "ai_disabled"` y `type: "urn:tpi:llm:problem:ai-disabled"`. Nunca expone si el
   motivo interno fue `NO_AI` o `UNKNOWN`.

### B. Tutor y @agente
- **`POST /tutor/interactions`:** Al iniciar el turno, si el curso no usa IA, responde inmediatamente `200 OK` con
  `state: "unavailable"`, `origin: "unavailable"`, `incident_reason: "ai_disabled"` y el mensaje fijo:
  *«El tutor con IA no está habilitado para este curso.»* (o su versión en inglés). No descuenta cuota, no genera
  `ai_call_log` y no guarda turnos con IA.
- **Mención @agente (`POST /v1/agent/mentions`):** Responde `204 No Content` mediante descarte sin RAG ni modelo.

### C. RAG (Ingesta y Consulta)
- **Consulta:** `RagQueryService.retrieveCohortContext` devuelve contexto vacío sin invocar embedder; `POST /rag/chat`
  responde 409 `AI_DISABLED`.
- **Ingesta:** `RagIngestionJobWorker` marca jobs de cursos sin IA como `DEFERRED_NO_AI` y publica `MATERIAL_INDEXED`
  con `chunk_count: 0`. El nuevo worker diferido (`RagDeferredIngestionResumeWorker`) reanuda jobs pendientes cuando la
  cohorte pasa a tener IA.
- **Baja lógica:** Eventos `COURSE_MATERIAL_RETIRED` o `COURSE_ARCHIVED` cancelan los trabajos diferidos.
- **Reindex:** El store de reindex excluye chunks de cohortes sin IA.

### D. Generador de Preguntas
- Creación (`POST /v1/courses/{courseCohortId}/generation-requests`) y regeneración responden 409 `AI_DISABLED`.
- En caso de perder la IA con un job encolado, `GenerationJobRunner` finaliza el job como `FAILED` con motivo `ai_disabled`
  sin invocar al modelo.

### E. Calibración de Curso
- Los endpoints de calibración de curso (`CalibrationRunController`, verificaciones y subcalibraciones) responden 409 `AI_DISABLED`.
- `CalibrationRunWorker` verifica el modo antes de ejecutar.
- La calibración institucional (`/admin/institutional-calibration/**`, alcance `PLATFORM`) no depende de un curso y continúa activa.

### F. Moderación de Chat
- En cohortes sin IA, `ModerationCandidateDecisionService` solo ejecuta la capa determinista (`FallbackModerationPort`).
  - `THREAT` → `BLOCK` (severidad ALTA).
  - `INSULT` → `BLOCK` (severidad MEDIA).
  - `SELF_HARM` → `PENDING` (para revisión humana del docente; no se re-modera con modelo).
  - `NONE` → `ALLOW` con `classifier_used: "deterministic"`. Excepción documentada a la regla H-1 ("nunca ALLOW sin verificar").
    Se registra una marca interna para auditoría en logs estructurados y métrica.

---

## 4. Evaluador aguas abajo (Desafíos y Motor)

Relevado y verificado el 2026-10-20 en las ramas develop de Desafíos (`c767552df`) y Motor de Evaluación (`b91e5d2`):

1. **Estado del intento:** Cuando un intento pertenece a un curso sin IA (`NO_AI` o `UNKNOWN`), `EvaluationEngine.forCourse`
   determina motor `RULES`. El intento queda estacionado en `deferred_evaluations` con el motivo interno `RULES_ENGINE_PENDING`
   y **no se emite ningún evento Kafka** hacia Desafíos.
2. **Cierre de desafío:** Desafíos emite `ANNOUNCEMENT` al Motor sin nota.
3. **Comportamiento en Motor:**
   - Motor cierra la evaluación en **neutro** (ajuste 0 %, XP base) al vencer el plazo del práctico (24 h por defecto).
   - Si el curso no tuvo chat con IA (el tutor sin IA no guarda turnos de conversación), el chequeo de evidencia existente
     detecta ausencia de chat y publica `SCORE_NOT_EVALUATED` con motivo `NO_CHAT`, haciendo que Motor cierre en neutro inmediatamente.
   - **Caso borde:** Si el curso tuvo chat con IA previo y la IA se desactivó antes del cierre, el intento espera hasta que se
     reactive la IA o venza el plazo del práctico para cerrar en neutro.
4. **Recomendación para observabilidad:** Los tableros y alertas de evaluaciones postergadas o diferidas deben **excluir
   explícitamente** `RULES_ENGINE_PENDING` y `COURSE_BUDGET_EXHAUSTED`, dado que representan esperas controladas por diseño
   y no fallas operativas o del servicio.

---

## 5. Hueco de diseño en Calibración (Clarification Q1 / FR-051)

Se identificó y documentó una interdependencia de diseño entre Cursos y llm-service:
- Para activar la IA en una cohorte, Courses exige `calibration_status = APPROVED` (tpi-course#111).
- Por política de costo cero, llm-service rechaza con 409 `AI_DISABLED` cualquier calibración de un curso sin IA.
- Consecuencia: **un curso que nace sin IA (`ai_enabled = false`) no puede calibrarse con IA y por lo tanto no puede encender la IA**.
- Decisión de producto: por ahora se mantiene la restricción estricta de cero LLM (409). Este hueco queda documentado como
  pendiente de resolución bilateral con el equipo de Cursos (Tema 02 / tpi-llm#158) para un hito posterior.

---

## 6. Actualización de Contratos (Cambios Aditivos)

1. **OpenAPI (`llm-service.openapi.yaml` 3.21.0 → 3.22.0):**
   - Esquema `AiDisabledProblem` (`urn:tpi:llm:problem:ai-disabled`).
   - Respuesta 409 `AiDisabled` documentada en generador, regeneración, calibración de curso, `/rag/chat` y `/rag/documents`.
   - Adición de `DEFERRED_NO_AI` al enum `state` de `RagIngestionJob`.
   - Inclusión de `AI_DISABLED` en los enums `failure_code` de `GenerationRequest`, `ShadowRun` y en la descripción de `CalibrationRun`.
   - Valor `ai_disabled` en la descripción de `incident_reason` del tutor.
2. **AsyncAPI (`llm-service.asyncapi.yaml` 9.10.0 → 9.10.1):**
   - Documentación en la ingesta de material: en cohortes sin IA se emite `MATERIAL_INDEXED` con `chunk_count: 0` y no se emitirá otro evento aunque la IA se active más tarde.
3. **Contrato Desafíos Prácticos (Tema 05):**
   - Suma del motivo `ai_disabled` (con `origin: unavailable`) a la tabla de situaciones del tutor.
4. **Contrato de Moderación (Tema 11):**
   - Nota aclaratoria de excepción a la regla H-1 para cohortes sin IA (`ALLOW deterministic` para residuos no detectados).

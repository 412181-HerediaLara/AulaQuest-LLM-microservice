# G03 Evaluador: elegir el motor según el modo del curso (C2) — 2026-10-17

Registro de la rama `feature/evaluador-motor-segun-modo-curso`. El evaluador consulta el modo de IA que informa Cursos y elige el motor:
**modelo** si el curso es con IA o si no hay dato, **reglas** si es sin IA. No hay migración, flag nuevo ni cambio de contrato.

> **Actualización 2026-10-20 (Decisión D1 · curso sin IA = cero LLM):** Se revierte la excepción
> de evaluar con modelo ante `UNKNOWN`. Ahora `UNKNOWN` (Courses caído, 404 o sin dato) resuelve
> **reglas** (`RULES`) igual que `NO_AI`. Una falla de Cursos ya **no evalúa con modelo**; el intento
> queda estacionado en `RULES_ENGINE_PENDING` (fail-closed, cero gasto de LLM). Ver registro
> `2026-10-20-g03-curso-sin-ia-sin-llm.md`.

## 1. Qué hay

| Pieza | Dónde | Qué hace |
|---|---|---|
| Política | `domain/evaluation/EvaluationEngine.forCourse` | `NO_AI`, `UNKNOWN` o nulo → `RULES` (D1: fail-closed); solo `AI_ENABLED` → `MODEL` |
| Selector | `application/service/EvaluationEngineSelector` | Lee el modo con `CourseAiModePort` (el lector existente de `ai_enabled`), registra la métrica y, si la consulta falla, deja un `WARN` y elige el modelo |
| Espera | `EvaluationOutcomeRecorder.deferToRulesEngine` | Un intento de un curso sin IA queda estacionado en `deferred_evaluations` con el motivo interno `RULES_ENGINE_PENDING` |
| Servicio | `AttemptEvaluationService.evaluate/retry` → `EvaluationOutcomeRecorder.unlessCourseWaits` | Consulta el motor después del filtro de evidencia y antes de la bolsa y del modelo; devuelve `RULES_PENDING` |
| Métrica | `llm.evaluator.engine{mode, engine}` | Cuenta cada elección por modo (`ai_enabled`, `no_ai`, `unknown`) y motor (`model`, `rules`); las series existentes no cambian |

## 2. Decisiones

- **Sin dato de Cursos se evalúa con reglas (Decisión D1, 2026-10-20):** Se revierte la decisión inicial de Lucas del 2026-10-17. Ante `UNKNOWN` (falla de Cursos, timeout o 404), el evaluador adopta la política general fail-closed y va a `RULES`. Una falla de Cursos ya no evalúa con modelo, garantizando cero consumo de LLM.
- **Sin respaldo entre motores.** Si el modelo falla en un curso con IA, el intento se difiere como hoy (`MODEL_UNAVAILABLE`, `INVALID_MODEL_RESPONSE`, `RUBRIC_UNAVAILABLE`) y se reintenta con el modelo. Un curso sin IA nunca llega al modelo, tampoco como respaldo.
- **Hasta C6 un intento sin IA espera estacionado** (aprobado por Lucas el 2026-10-17), igual que con la bolsa agotada: no publica `SCORE_DEFERRED` (el contrato no tiene un motivo que lo describa y Desafíos ya sabe que el curso es sin IA), no abre incidente y no consume reintentos. `last_reason` es `VARCHAR(64)` libre: no hace falta migración.
- **C6** tomará esos intentos de la cola de a uno, los evaluará con el motor de reglas y publicará la nota **por intento**, como el camino con modelo. El contrato es por `attempt_id` y no existe un evento de cierre del desafío, así que no se espera a que estén todos los intentos de un desafío.
- La interfaz del motor (envolver el modelo detrás de un puerto) se crea en C6, cuando tenga una segunda implementación real.

## 3. Qué no hace todavía

- **Camino de vuelta (revisión del PR #218):** si un curso pasa de sin IA a con IA (Courses informó mal o el docente lo cambió), `EvaluationOutcomeRecorder.resumeRulesParked` devuelve sus intentos `RULES_ENGINE_PENDING` a la cola y el reintento los evalúa con el modelo. Lo llama `DeferredEvaluationRetryWorker` en cada pasada, junto con la bolsa. Solo despierta con `AI_ENABLED` explícito: sin dato (`UNKNOWN`) siguen esperando, para que una falla de Courses no gaste modelo en un curso sin IA.
- **Recorrido completo (segunda revisión):** los cursos que esperan al motor de reglas no se van solos, así que `resumeRulesParked` los recorre por páginas en orden de id (`parkedCohortsAfter`) y cada pasada sigue desde el último revisado; al llegar al final vuelve a empezar. Así, con más cursos que el tope de la pasada (`batchSize`), ninguno queda sin revisar. El camino de la bolsa conserva su consulta (`parkedCohorts`, sin orden): tiene la misma limitación y queda como mejora aparte. El cursor vive en memoria: con varias réplicas del servicio, cada una recorre por su cuenta; repite trabajo pero no se equivoca, porque despertar un curso es idempotente.
- La métrica `llm.evaluator.engine` cuenta **pasadas de evaluación** (cada evaluación y cada reintento); la revisión de lo estacionado no suma.
- `llm.evaluator.deferred` suma la etiqueta `reason=RULES_ENGINE_PENDING`, igual que ya hace `COURSE_BUDGET_EXHAUSTED`. Un tablero o una alerta que sume el total de diferidos como fallas tiene que excluir esos dos motivos: no son caídas.
- Con la compuerta de la bolsa encendida, el modo se consulta dos veces por intento (motor y bolsa), pero `GatewayCourseAiEnabledClient` cachea 60 s por cohorte: no son dos llamadas a Courses. Con la compuerta apagada (por defecto) se consulta una sola vez.
- **Cambio visible:** Courses ya responde `ai_enabled` (PR #215, ver [09 — Modo IA por curso](../03-capacidades-de-ia/09-modo-ia-por-curso.md)). Desde este cambio, los intentos de una cohorte con `ai_enabled = false` dejan de evaluarse con modelo y **esperan sin nota hasta C6**. Se decidió salir sin flag (Lucas, 2026-10-17): antes esas cohortes consumían modelo, en contra de la regla acordada el 2026-10-09.
- Un `404` de Courses o una falla sin valor en caché resuelven `UNKNOWN` y se evalúan con reglas (`RULES`, D1), quedando `RULES_ENGINE_PENDING` sin gastar modelo.

## 4. Pruebas

`EvaluationEngineTest` (política), `EvaluationEngineSelectorTest` (los tres modos, modo nulo, falla de Cursos, métrica) y `AttemptEvaluationCourseEngineTest` (sin IA: estaciona sin modelo ni eventos, también en el reintento; con IA y sin dato: nota del modelo como antes; modelo caído: se difiere sin pasar a reglas).
Los resultados del gate completo se informan en la entrega, no en este documento.

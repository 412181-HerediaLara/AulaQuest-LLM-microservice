# EP-06 — Evaluación real, score y apelación: estado al 2026-10-09

> **Historia del documento.** La auditoría del 2026-09-12 concluyó "🔴 No iniciado": no había evaluador,
> ni tabla de evaluación, ni apelación. Ese veredicto ya no es cierto. Esta versión describe lo que hay en
> `develop` hoy. La contradicción de alcance que planteaba (EP-06 dentro o fuera del MVP) se resolvió para la
> apelación en [ADR-025](../../../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md).

## Veredicto: 🟡 Construido en su mayor parte; falta la conformidad de Tema 05

| Pieza que pide la épica | Estado | Dónde está |
|---|---|---|
| Consumir el cierre de intento (`ATTEMPT_CLOSED`) | 🟢 | `PracticeAttemptClosedListener`, con dedupe por `eventId` y rechazo a `event_dead_letter` |
| Calcular las dimensiones de un intento real | 🟢 | `AttemptEvaluationService`: rúbrica institucional de 5 dimensiones; las modulares de N dimensiones están detrás de `llm.evaluation.modular-rubrics.enabled` (apagado) |
| Skills activas del curso en el prompt del evaluador | 🟡 | `EvaluatorSkillDirectives` (US #7638), detrás de `llm.evaluation.skills.enabled` (apagado): encenderlo cambia la nota |
| Persistir la evaluación con sus versiones | 🟢 | `published_evaluations` y tablas hijas (V51, V66), append-only por trigger |
| Publicar `SCORE_CALCULATED` por outbox | 🟢 | `EvaluationOutcomeRecorder` y `llm.event_outbox` |
| Diferir sin perder ni duplicar si el evaluador está caído | 🟢 | `SCORE_DEFERRED`, reintento automático con backoff, incidentes de evaluador caído (US #369) |
| Nota explicada para el alumno | 🟢 | `GET /api/llm/attempts/{attemptId}/evaluation` (US #4423) |
| Lectura docente de las evaluaciones del curso | 🟢 | `GET /api/llm/courses/{courseId}/evaluations` y el detalle por intento (US #4998) |
| Apelación del alumno | 🟢 (código) | `POST /api/llm/attempts/{attemptId}/appeal`, `evaluation_appeals` (V79), una por evaluación, plazo de 14 días (US #4424) |
| Corrección docente append-only | 🟢 (código) | `POST /api/llm/courses/{courseId}/attempts/{attemptId}/evaluation/corrections`, `evaluation_corrections` (V80); la original no cambia |
| Informar la nota corregida a Tema 05 | 🟡 | `SCORE_CORRECTED`, apagado por `llm.evaluation.score-corrected-event.enabled` hasta que Tema 05 confirme |
| Bloquear el cierre de un curso con puntajes pendientes | 🔴 | No existe |

## Qué falta

- **Conformidad de Tema 05** sobre `SCORE_CORRECTED`: cómo lo consumen y cómo se lo pasan al motor de desafíos.
  Hoy filtran solo `SCORE_CALCULATED` y `SCORE_DEFERRED` y descartarían el evento nuevo.
- **API Gateway:** habilitar `llm.evaluation.appeal` junto con `llm.evaluation.read`, y el acceso docente a las
  rutas de lectura, apelaciones y correcciones.
- **Tiempos entre mensajes:** la transcripción de `ATTEMPT_CLOSED` no garantiza marcas de tiempo; el CA2 de la
  US #4424 queda parcial hasta que Tema 05 las declare.
- **Estado de la apelación para el alumno:** hoy no puede verlo desde `llm-service` (solo `current_score` tras
  una corrección). No lo piden los CA de la US #4424; sería un cambio aditivo del OpenAPI, a consultar.
- **Total de la nota corregida:** lo fija el docente y no se valida contra los pesos de la rúbrica (ADR-025).
- **Muestreo de auditoría y marca de "requiere revisión"** (US #5029): fuera de esta entrega.
- **Plazo por curso:** hoy el plazo para apelar es global (`llm.evaluation.appeal-window-days`); que lo
  configure el docente por curso necesita una migración y un endpoint docente.
- **Bloqueo de cierre de curso:** sin construir.

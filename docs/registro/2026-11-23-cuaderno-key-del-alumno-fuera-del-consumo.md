# Cuaderno: las llamadas auxiliares de un turno con la key del alumno no son consumo del curso

Fecha: 2026-11-23. Migración V335 (aprobada por Lucas el 2026-11-23). Sin cambio de contrato.

- **Decisión anterior.** Un turno del cuaderno con la key propia del alumno corre sus llamadas auxiliares
  (embedding, clasificador de intención, revisión de fuga) dentro de `AiCallScope.withSystemKeyOnly`: salen por la key
  de la plataforma y quedan en `llm.ai_call_log` con dominio `agent` y un alcance distinto de `USER` y `STUDENT`. Las
  consultas de consumo solo excluían `USER` y `STUDENT`, así que las sumaban al curso y a la organización. Ninguna
  columna las distinguía (`notebook_credit_usage` también es `false` cuando el curso no cobra créditos).
- **Motivo.** Un turno que responde con la key del alumno no debe aparecer como consumo de la key de la organización.
- **Regla vigente.**
  - V335 suma `llm.ai_call_log.student_key_turn` (`BOOLEAN NOT NULL DEFAULT FALSE`); las filas existentes quedan en
    `FALSE`.
  - `AiCallAttribution` suma `studentKeyTurn`. `AgentChatService` (turno con la key del alumno) y `NotebookPdfWriter`
    (PDF con la key del alumno) abren su alcance con `withStudentKeyTurn(true)`, y `AiCallLogRepository` guarda la marca.
  - Las consultas de consumo dejan afuera esas filas: `AiConsumptionRepository` (`PLATFORM_SPEND`: consumo de admin,
    por curso y por usuario), `JdbcCourseConsumptionQueries` (consumo del curso y por alumno) y `CourseCreditSql`
    (alumnos candidatos del curso).
  - No cambia: el contador de interacciones por carril (`COURSE`/`STUDENT_KEY` en
    `llm.agent_chat_interaction_usage`) ni la key con la que salen esas llamadas.
- **Fuera de este cambio.** `AiCallLogRepository.USAGE_SINCE_SQL` (reconstrucción de los topes de la plataforma) las
  sigue contando: es dinero real de la key de la plataforma y sacarlas de los topes quitaría protección. Queda a
  decisión del dueño del servicio.
- **Evidencia de prueba.** `AgentChatNotebookGuardsTest` (la marca está en el alcance del clasificador con la key del
  alumno y no con la del curso), `AiCallLogStudentKeyTurnIT` (Postgres real: la columna se guarda y el consumo del
  curso y por alumno no la suma), `FlywayMigrationResolutionTest` y los IT de upgrade con la cabeza en V335. Se pensó como V334, pero `develop` la tomó para `V334__byok_catalog_only`.

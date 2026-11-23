# Cuaderno: el alumno elige la key y el tope diario con key propia es configurable

Fecha: 2026-11-22. Feature aditiva del back (el front va después, detrás de su bandera). Contrato 4.127.0 (se publicó como 4.126.0 y pasó a 4.127.0 al integrar develop, que ya la usaba).
Migraciones V328 y V329, aprobadas por Lucas el 2026-11-22 (el plan las numeraba V307/V308; develop ya llegaba a V327).

## Reglas

1. Sin ninguna key cargada: solo la del curso, con sus límites y créditos (`reason = NO_KEY`, `choice = course`).
2. Con key cargada, elige el alumno: `PUT /courses/{courseId}/agent/notebook/key` con `{"source": "course" | "student"}`.
   Sin fila de preferencia rige `student`, que es lo que hacía el cuaderno hasta ahora.
3. Si eligió su key y no sirve (`FAILING` o `SUSPENDED`), el cuaderno **no cae solo a la del curso**: el estado dice
   `reason = KEY_FAILING` y el chat responde 424 `LLM_STUDENT_KEY_FAILED` (`params.reason`: `invalid_key`,
   `rate_limited` o `quota_exhausted`) antes de llamar a ningún modelo y sin cobrar nada. Solo el alumno cambia.
4. Key de otro proveedor que el modelo del curso, o curso sin modelo: responde con la del curso y su `reason`
   (`PROVIDER_MISMATCH`, `NO_COURSE_MODEL`), como antes (decisión de Lucas).
5. Con key propia: sin límite del curso ni créditos, pero con el tope diario antiabuso, ahora configurable.

## Qué cambió

- **Preferencia.** `NotebookKeyPreferencePort` + `JdbcNotebookKeyPreference` sobre `llm.notebook_key_preference` (V328,
  PK organización + curso + alumno, `key_source` COURSE/STUDENT). `NotebookKeyPreferenceService` acepta `course` siempre y
  `student` solo si hoy respondería con ella (422 `source` con `params.reason`). `NotebookKeyController` usa los mismos
  permisos y la misma puerta que el resto del cuaderno del alumno (`NotebookAccess`).
- **Resolver.** `NotebookKeyResolver` lee la preferencia después del interruptor y mira también las keys no activas del
  proveedor del curso, para distinguir "no sirve" de "no tiene". `NotebookKeyChoice` suma `choice` y `failure` y deriva
  `applicable`, `blocked` y `ownLane`. `has_key` pasa a ser "alguna key cargada".
- **Chat.** `NotebookRuntime.studentKey` corta con el 424 cuando la elección está bloqueada. El texto del 424 (también el de
  una falla en la llamada) ahora dice "elegí la key del curso en la configuración del cuaderno" en lugar de "quitala".
  El armado del 424 quedó en `StudentKeyFailures` para usar el mismo en los dos lugares.
- **Estado.** `NotebookStatusView.Key` suma `choice` y `student_daily_limit` (el tope con key propia que rige en el curso,
  aunque hoy responda la del curso; lo pidió el front para la tarjeta «Mi key» y Lucas lo aprobó el 2026-11-22). Van en
  un sub-record `@JsonUnwrapped` para no pasar de 6 componentes. El `PUT .../key` devuelve el mismo objeto. Con
  `KEY_FAILING` el uso informado es el del carril de la key propia y `credits` va en null.
- **Tope diario.** V329 suma `student_key_daily_limit` (organización NOT NULL DEFAULT 300; curso nullable).
  `NotebookInstitutionPolicy.Switches` lleva el valor (1 a 1000; sin fila, `llm.agent.notebook.student-key-daily-ceiling`).
  El ADMIN lo manda en `questions.student_key_daily_limit` (optativo: si falta se conserva). El docente con su key lo fija
  en `student_key_daily_limit` (optativo; `null` vuelve a la organización), entre 1 y el de la organización; además, al
  resolver, un valor del curso nunca rige por encima del de la organización. `NotebookInteractionAllowance` toma el tope del
  carril `STUDENT_KEY` de `NotebookCourseSettingsService.effective()` y dejó de tener su propio `@Value`.

## Pruebas

Unitarias: `NotebookKeyResolverTest` (matriz: sin key, key activa, elección curso con key activa o fallando, key
`FAILING`/`SUSPENDED` elegida, proveedor distinto, sin modelo, interruptor apagado, elección a evaluar),
`NotebookKeyPreferenceServiceTest`, `NotebookKeyControllerTest`, `NotebookRuntimeTest` (424), `AgentChatNotebookGuardsTest`
(424 sin llamar a ningún modelo ni cobrar), `NotebookStatusServiceTest`, `NotebookStudentKeyDailyLimitTest` (allowance con
tope de la institución, del curso, techo y sin fila; PATCH ausente/null/fuera de rango; ADMIN hasta 1000 y conservación),
y los MockMvc de `NotebookCourseSettingsControllerTest` y `NotebookInstitutionSettingsControllerTest`.
`FlywayMigrationResolutionTest` sube la cabeza a V329. Con Testcontainers: `FlywayV328NotebookKeyChoiceTest`
(V328/V329 sobre una base en V327 con una organización ya guardada, y los tres adapters JDBC).

## Fuera de alcance

Límites de archivos/links/notas, selector de modelo con key propia, créditos y `ATTEMPT_CLOSED`. El front (`plan-notebook-
elegir-key-FRONT.md`) consume `choice`, los `reason` nuevos y el `PUT .../key`.

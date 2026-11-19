# Cuaderno del alumno: topes por curso, límite de interacciones y key propia

Fecha: 2026-11-18. Migraciones V293 y V294 (tablas nuevas), aprobadas por Lucas el 2026-11-18. OpenAPI 4.107.0.

## Por qué
- El tamaño máximo de un archivo propio era global y no había tope de cantidad de archivos.
- La cuota diaria del cuaderno (`QuotaRegistry.FUNCTION_AGENT_CHAT`) tenía tres problemas: vivía en memoria (se perdía al
  reiniciar y no servía con varias réplicas), no distinguía curso y no era configurable.
- El alumno no podía usar su propia key en el cuaderno, así que el uso lo pagaban siempre el docente o el admin.

## Topes de archivos (F1)
- `V293__notebook_course_settings.sql`: `llm.notebook_course_settings`. Guarda por curso `max_file_bytes`, `max_files`,
  `interaction_limit` e `interaction_period`; un `NULL` deja el default del servicio.
- `GET`/`PUT`/`DELETE /courses/{courseId}/agent/notebook/settings` (`NotebookCourseSettingsController`), con los
  permisos que ya existían `llm.course-agent.read` / `llm.course-agent.write`.
  - La API habla en MB; la base guarda bytes.
  - Devuelve lo fijado, `effective`, `defaults` y `ceilings`.
  - Fuera de rango, 422 `VALIDATION_ERROR` con el campo.
- `NotebookFileGate` aplica los topes bajo el lock de altas del alumno:
  - cuenta **cualquier archivo** (`kind = FILE`); los links y las notas siguen bajo `max-own-sources`;
  - pasar la cantidad da 409 `LLM_NOTEBOOK_FILE_LIMIT_REACHED`;
  - el 413 `LLM_NOTEBOOK_FILE_TOO_LARGE` suma `maxFileMb`.
- Defaults y techos: `max-files` (10), `max-file-bytes-ceiling` (25 MB, lo que corta el multipart),
  `max-files-ceiling` (50).

## Límite de interacciones (F2)
- `V294__agent_chat_interaction_usage.sql`: `llm.agent_chat_interaction_usage (course_cohort_id, learner_id,
  period_start, organization_id, used)`.
  - El consumo es una sola sentencia (`INSERT … ON CONFLICT … WHERE used < límite`), así que dos preguntas a la vez no
    pasan juntas el límite.
  - Una respuesta que falla o se cancela devuelve la interacción.
- `NotebookInteractionAllowance` reemplaza a `QuotaRegistry` para el cuaderno y para el chat 1 a 1, que comparten
  contador. `QuotaRegistry` sigue para el tutor y las menciones.
- Default: 40 por día (`llm.agent.chat.daily-quota`), sin cambio para un curso que no fija nada. Techo:
  `interaction-limit-ceiling` (1000).
- Períodos (`InteractionPeriod`), en `llm.agent.notebook.reset-zone` (`America/Argentina/Cordoba`):
  - `DAILY`: 00:00;
  - `WEEKLY`: lunes 00:00;
  - `MONTHLY`: día 1 a las 00:00.
- Al agotarse, 429 `LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED` con `Retry-After`, `limit`, `period` y `resets_at`.
  **Cambia**: antes era `LLM_QUOTA_EXCEEDED`.
- `GET /agent/notebook` suma:
  - `usage`: `unlimited`, `limit`, `used`, `remaining`, `period`, `resets_at`;
  - `credits`: `enforcement`, `available_credits` en créditos enteros (`usd * 100000`), `resets_at` siempre null,
    porque los créditos los recarga el docente.

## Key propia del alumno (F3)
- `NotebookKeyResolver` responde con la key del alumno solo si se cumplen las tres condiciones:
  1. el curso lo permite (`NotebookStudentKeySwitch`);
  2. el alumno tiene una key `ACTIVE`;
  3. la key es del proveedor del modelo que el curso ya usa para el cuaderno (`AGENT` del curso, o el global).

  Nunca amplía los modelos. Si no responde con la del alumno, dice por qué: `SWITCH_OFF`, `NO_KEY`,
  `PROVIDER_MISMATCH` o `NO_COURSE_MODEL`.
- **El interruptor del docente lo hace otra persona.** Mientras tanto, `DefaultNotebookStudentKeySwitch` lee
  `llm.agent.notebook.student-key-default` (apagado). Al integrar el interruptor real, solo cambia esa clase.
- `ModelInvocationService.invokeAgentWithStudentKey`: un solo intento con la credencial del alumno y el despliegue
  del curso, por el AI Gateway y con alcance `STUDENT` en `ai_call_log`.
- Con la key del alumno:
  - no se cuentan interacciones ni se pasa por `MultidomainBudgetGate`;
  - no se usa la key del docente (`personalFirst`) ni la del sistema para generar.
- Si su key falla, 424 `LLM_STUDENT_KEY_FAILED` (`provider`, `reason`: `timeout` o `provider_error`), sin caer a
  otra key.
- `GET /agent/notebook` suma `key`. Con `source: student`, `usage.unlimited` es true, `credits` es null y
  `remaining_questions`/`daily_quota` van en null. **Cambia**: antes nunca eran null.
- **Siguen con la key del sistema y no se cobran al alumno**: el embedding de la pregunta (tiene que coincidir con el
  índice), la moderación y la lectura de las fuentes propias.

## Ajustes por la revisión del PR #528
- **Techo antiabuso con key propia.** V294 suma `lane` (`COURSE` / `STUDENT_KEY`) a la clave del contador.
  - Con key propia, cada pregunta cuenta contra `llm.agent.notebook.student-key-daily-ceiling` (300 por día),
    porque el embedding y la moderación siguen saliendo de la plataforma.
  - No cobra créditos ni consume el límite del docente.
  - Al llegar responde el mismo 429, con `params.lane`.
- **`GET /agent/notebook/messages`** devuelve `remaining_questions` en null con key propia (`ChatView` pasa a
  `Integer`).
- **Fila de otra organización.** En la configuración y en el contador responde 404
  (`OrganizationScopeUnavailableException`, como el resto de los recursos ajenos), nunca 500 ni 429.
- **El 424 `LLM_STUDENT_KEY_FAILED`** solo cubre los fallos del proveedor: `ModelTimeoutException`,
  `ModelUnavailableException` y `ProviderUnavailableException`. Un error interno sigue como 500.
- **`JdbcModelProviderLookup`** ignora un proveedor sin id público, en lugar de tirar un NPE.
- **`PUT /settings`.** Un campo que no viene se conserva; un `null` explícito vuelve al default.
- **Techos de interacciones por período** (`interaction-limit-ceilings`): 200 por día, 1000 por semana y 3000 por
  mes. El techo por archivo baja a 24 MB, por debajo del multipart (25 MB), para que un archivo grande llegue siempre
  al 413 propio.
- **El cupo por alumno de `QuotaRegistry.setLimit` no se perdió.** Solo lo llamaban los tests, y para
  `agent_chat` vivía en memoria. Ninguna ruta de producción lo usaba.

## Segunda revisión del PR #528
- **Tope total de fuentes.** Reemplazado en la tercera revisión por topes separados (ver abajo).
- **`PUT /settings`.**
  - Rechaza con 422 los campos desconocidos y un `max_file_mb` que desborda al pasar a bytes (`Math.multiplyExact`).
  - Lee, combina y guarda dentro de una transacción con `pg_advisory_xact_lock` del curso (`NotebookSettingsPatch`),
    así dos docentes a la vez no se pisan.
- **Turnos con key propia.** Sin el gate de créditos, el turno se toma antes de correr: `notebook_turns.updated_at` en
  el futuro funciona como lease. Un segundo pedido con la misma `Idempotency-Key` mientras corre da 409
  `LLM_NOTEBOOK_TURN_IN_PROGRESS`. Si falla, se suelta; si el proceso muere, vence solo. No requiere cambio de esquema.
- **El 424** clasifica el `ProviderException` por categoría: `invalid_key` (401/403), `rate_limited` (429),
  `quota_exhausted` (cuenta sin saldo), `timeout` y `provider_error`. Configuración inválida, pedido inválido y
  bugs nuestros siguen como 500.
- **V294** suma `period` a la clave del contador: cambiar el período no arrastra ni mezcla conteos.
- **`InfoView`** marca con `@JsonIgnore` sus accesores de compatibilidad.
- **Organización en otro hilo:** no aplica. `MultidomainBudgetGate` e `IndividualBudgetInvocation` ejecutan el
  cuerpo en el mismo hilo (`body.get()`), así que el alcance de organización del pedido sigue vigente.

## Tercera revisión del PR #528
- **Clasificador de intención con key propia.** En esos turnos sale con la key del sistema y nunca con la key personal
  del docente: `AiCallScope.withSystemKeyOnly` marca el turno y `ModelInvocationService` lo respeta.
  - Por turno, lo único que llama a un modelo fuera de la key del alumno es el clasificador (`MODERATOR`) y el
    embedding de la pregunta. Los dos son costo de plataforma, acotado por el techo de 300 por día.
  - La revisión de fugas es determinística y la búsqueda solo usa el embedding: ninguna de las dos llama a un modelo.
- **Topes separados.** Los archivos cuentan contra `max_files`; los links y notas, contra `max-own-sources`. Esto
  reemplaza el `max()` de la vuelta anterior: 30 PDFs ya no dejan sin lugar a una nota.
- **El 424** queda solo para causas de la credencial: `invalid_key`, `rate_limited` y `quota_exhausted`. Un plazo
  vencido, una caída del proveedor o un despliegue retirado siguen como cualquier falla del modelo.
- **`limits.max_own_sources` mantiene su significado** (pedido del front, OK de Lucas): sigue siendo el total de
  fuentes propias (`max_files` + links y notas), así el front de `develop` no se rompe con un despliegue desfasado. Se
  suma `limits.max_links_and_notes` con el tope de links y notas. El 409 trae los dos (`maxLinksAndNotes`,
  `maxOwnSources`).
- **`consume`** devuelve la fila (`Slot`) que cobró, y `release` libera esa misma, aunque el docente haya
  cambiado el período.
- **Defaults de interacciones por período** (`interaction-limit-defaults`: 40 por día, 200 por semana, 800 por mes).
  Cambiar solo el período toma el default del período nuevo, nunca arrastra un límite pensado para otro y no da 422
  sobre un campo no enviado. La respuesta suma `defaults.interaction_limits`.
- **`usage` con key propia** informa el carril `STUDENT_KEY` (techo diario, usadas, `resets_at`) con `lane`.
- **Merge de `origin/develop`** (25 commits): no sumó migraciones, así que V293 y V294 siguen libres. `develop` ya
  había usado la 4.106.0 del contrato, por eso este cambio pasa a 4.107.0.
- **El cupo por alumno de `QuotaRegistry` no aplica.** Ni en la rama ni en `develop` hay un endpoint de admin o un
  controller que lo fije: `setLimit` solo se llama desde tests.

## Pruebas
- Dominio: `NotebookFileLimitsTest`, `InteractionPeriodTest`.
- Servicios:
  - `NotebookCourseSettingsServiceTest`;
  - `NotebookInteractionAllowanceTest` (zona del curso, semana desde el lunes, 429 con `Retry-After`, devolución);
  - `NotebookKeyResolverTest` (las cuatro razones y que nunca amplía modelos);
  - `NotebookStatusServiceTest` (créditos ENFORCE/OBSERVE/OFF y nada con key propia);
  - `NotebookSourceServiceTest`.
- `AgentChatNotebookGuardsTest`:
  - con key propia no cuenta interacciones, no consulta la key del docente y no llama al modelo del curso;
  - responde aunque las interacciones estén agotadas;
  - una key que falla da 424 sin caer a la del curso;
  - el chat viejo nunca la usa.
- Controllers: `NotebookCourseSettingsControllerTest`, `NotebookControllerTest`, `AgentChatControllerTest`.
- Contrato y permisos: `OpenApiContractTest`, `LlmErrorCodeContractTest`, `PersonRoutePermissionsTest`.
- IT:
  - `NotebookCourseSettingsIT` (con concurrencia: 20 consumos simultáneos con límite 5 dejan exactamente 5);
  - `AgentChatHttpIT` (429 nuevo);
  - upgrades con V293 y V294.

# ADR-036 — Catálogo BYOK sin credencial de la organización

Estado: propuesto. Reemplazado parcialmente por ADR-037 (BYOK solo desde su catálogo): la coexistencia con los modelos de credenciales y la regla de B3 (solo compatibles con OpenAI) ya no rigen.
Fecha: 2026-11-21.
Relacionados: ADR-034 (BYOK del alumno en el asistente), ADR-035 (integración con Codex y modelos habilitados),
ADR-032 (modo por función), ADR-033 (asistente por niveles).
Modifica: la decisión de ADR-034 de que el proveedor del alumno sale solo de los modelos de una credencial del
sistema, y la lista fija de proveedores de ADR-035 (los modelos de catálogo sin credencial dejan de ser solo de Codex).

## Contexto

Hasta ahora, para que un alumno pudiera usar su key con un proveedor (Groq, OpenRouter, DeepSeek...) la organización
tenía que cargar antes una credencial propia de ese proveedor y registrar un modelo de chat: sin credencial no había
proveedor que ofrecer. Eso obliga a la organización a tener una cuenta y una key que no va a usar, solo para publicar
la URL. Además, un profesor no podía ofrecer a su curso un proveedor o un modelo que la organización no hubiera
cargado.

## Decisiones

**B1–B14 (catálogo)**

- **B1 — Quién carga.** El ADMIN carga para toda la organización; el PROFESOR, solo para su curso.
- **B2 — Qué se carga.** Un proveedor de una lista fija de conocidos (`llm.student-keys.catalog.known-providers`:
  `id`, `label`, `base-url`, editable sin código) u «otro proveedor» con nombre y URL propios.
- **B3 — Solo compatibles con OpenAI.** Todo proveedor del catálogo usa el adaptador `openai-compatible`. Anthropic,
  Gemini y Codex no se cargan por aquí. Los hosts `chatgpt.com`, `api.anthropic.com` y
  `generativelanguage.googleapis.com` están reservados: 422.
- **B4 — URL.** Se valida con `StudentEndpointRules.acceptable(url, insecure)` (https, sin IP privada ni interna),
  sin credenciales embebidas, sin query ni fragmento; se guarda sin barra final.
- **B5 — Retención.** Lo que carga el profesor lo acepta el profesor para su curso (`accept_retention: true`).
- **B6 — Interruptor `teachers_can_add`.** Por organización, apagado por defecto (`GET`/`PUT
  /admin/student-keys/settings`). Apagado, el profesor no agrega (403 `BYOK_CATALOG_TEACHERS_OFF`), pero lo ya cargado
  sigue funcionando y puede borrarlo. Cada proveedor se sigue apagando con el interruptor por proveedor existente.
- **B7 — Lo del ADMIN queda marcado.** El modelo que carga el ADMIN nace marcado para el Agente de código
  (`byok_enabled_model.code_agent_enabled = true`) y, si la retención del host no es `FORCED_NO_STORE`, con la
  retención aceptada en el mismo alta (`accept_retention`, 422 si falta).
- **B8 — Lo del profesor no pasa por la marca del ADMIN.** El alta del profesor crea también su marca (y su
  aceptación); el despliegue es del curso y solo ese curso lo ve.
- **B9 — Mismo host, mismo proveedor.** El identificador sale del host (`ByokProviderId.of("openai-compatible",
  url)`), así la key del alumno vale en el catálogo de la organización y en el de los cursos. Si ya existe ese
  identificador con otra URL: 409; con la misma URL se reutiliza (el alta del curso responde 200 con el de la
  organización y no duplica).
- **B10 — Bajas.** Borrar un proveedor es baja lógica (`removed_at`) y baja de sus modelos de organización y de
  cursos; un modelo se borra o, si un curso lo tiene fijado, queda `DISABLED`. Los cursos ven lo fijado como
  `valid: false`. Las keys de los alumnos no se borran.
- **B11 — Ids de modelo.** Texto libre con la validación de Codex (`MAX_MODEL_ID`, caracteres permitidos); no se
  consulta al proveedor.
- **B12 — Contrato aditivo.** OpenAPI 4.112.0 → 4.113.0; este ADR.
- **B13 — Migración V302** (`V302__byok_catalog_without_credential.sql`).
- **B14 — Front.** Alta y baja en la pantalla de admin «Keys de alumnos» y en la pestaña del curso (con
  `teachers_can_add`), más el interruptor de B6.

**C1–C4 (alcance)**

- **C1 — Lista del servidor.** Un proveedor del catálogo (fila vigente en `byok_provider` de la organización, de
  cualquier alcance) queda admitido aunque no esté en `llm.student-keys.admitted-providers`; esa lista sigue
  limitando los que salen de credenciales. Gemini nunca entra por el catálogo.
- **C2 — Alcance.** Desde el 2026-11-23, el Cuaderno del alumno también usa los modelos del catálogo que el curso
  fijó para `code_agent`, con los mismos filtros de proveedor, habilitación y retención. No modifica la configuración
  del asistente ni su modo de práctica. Ver [registro del cambio](../../registro/2026-11-23-cuaderno-modelos-del-curso-con-key-propia.md).
- **C3 — Lista fija.** `openai`, `groq`, `openrouter` y `opencode` están verificadas en producción; `deepseek`,
  `mistral`, `together` y `xai` no se verificaron (comentario en `application.yml`).
- **C4 — Modelos del profesor.** Puede agregar modelos a un proveedor de la organización (creado por el ADMIN) o a uno
  de su curso.

**Límites (anti-abuso):** por curso 10 proveedores y 50 modelos; por organización 50 proveedores y 200 modelos.
Exceder responde 422 con `params.max`.

**Visibilidad para el alumno.** `GET /me/assistant-key`, `PUT /me/assistant-key/{provider}` y `POST
.../connection-test` aceptan `course_ids` opcional (hasta 30 ids separados por coma): se descartan los cursos donde no
es alumno activo y los proveedores del catálogo de los demás quedan admitidos junto con los de la organización.
`PUT /me/assistant-key/order` no recibe cursos. Alternativa descartada: admitir los proveedores de curso a nivel
organización (rompe el aislamiento por curso).

**Permisos.** Sin códigos nuevos: admin con `llm.catalog.read`/`llm.catalog.write` y rol `ADMIN`; curso con
`llm.student-key-policy.manage` y la autorización de docente del curso (editor para las altas y bajas). Se agrega el
código de error `BYOK_CATALOG_TEACHERS_OFF` (403).

## Consecuencias

- La organización publica un proveedor sin tener una credencial suya; el alumno guarda su key y el turno sale con
  ella contra la URL del catálogo.
- El catálogo del curso es privado de ese curso: no aparece en otros cursos ni en la vista del admin
  (`GET`/`PUT /admin/byok-models` no tocan los despliegues de curso).
- Quien carga una URL decide a dónde viaja el código del alumno; por eso B4, B3 y la aceptación de la retención (B5,
  B7) son obligatorias y los hosts de otros adaptadores están reservados.
- Migración V302: tabla `llm.byok_provider`, columnas `byok_provider_id` y `byok_course_cohort_id` en
  `llm.model_deployments` (con sus CHECK e índice) y `llm.student_key_settings.teachers_can_add` (por defecto
  `false`). Solo agrega; no reescribe filas existentes.
- Despliegue: llm antes que el front, porque el front llama las rutas nuevas.

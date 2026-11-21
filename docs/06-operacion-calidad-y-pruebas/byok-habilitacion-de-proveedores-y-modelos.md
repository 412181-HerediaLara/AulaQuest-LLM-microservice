# BYOK del alumno — checklist manual para habilitar proveedores y modelos

Este documento es la condición para **encender Gemini** como proveedor de key propia del alumno (AC-19), para **marcar un modelo como BYOK del nivel socrático** (AC-59) y para **verificar `store:false` con una key real de OpenAI** (AC-L5). Contexto de diseño: [ADR-034](../00-gobierno-y-evolucion/adr/ADR-034-byok-del-alumno-en-el-asistente.md).

Regla de oro: ninguna key, ni completa ni en fragmento, va en este archivo, en logs, en PRs ni en capturas. La evidencia se guarda enmascarada y fuera del repo (o con la key tachada).

## 1. Alcance

- Los proveedores salen de los modelos que el ADMIN marca en `/admin/byok-models` (cualquier adaptador; véase la sección 7). Gemini sigue **apagado por defecto**: `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS` vacío admite todos menos `gemini` (`application.yml`, `admitted-providers`).
- Mientras `gemini` no figure explícitamente en esa lista, no se puede dar de alta ni usar una key de Gemini.
- La integración con Codex (`chatgpt-codex`) tampoco entra por defecto: hay que listarla en `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS`; su verificación manual es la sección 8.
- Este checklist completo, con evidencia, es lo que hay que tener antes de encenderlo. Un modelo nuevo para el nivel socrático requiere además la sección 4.

## 2. Requisitos

- Una **key propia de quien verifica**, creada en Google AI Studio.
- Para Gemini solo se valida el largo (la key de AI Studio puede empezar con `AIza` o con un formato nuevo como `AQ.`); no se rechaza por prefijo.
- La key la carga la persona. Ningún agente la lee ni la escribe; no se pega en archivos, logs ni PRs.
- Un entorno de prueba (local o staging) con `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS=openai,gemini`. Nunca se prueba primero en producción.

## 3. Checklist de Gemini

Completar una fila por verificación. Si algo falla, no se enciende.

| ✔ | Verificación | Resultado esperado | Fecha | Responsable | Evidencia (dónde quedó) |
|---|---|---|---|---|---|
| ☐ | Alta de la key y prueba de conexión | Ambas aceptadas (2xx); key con otro formato → 422 `STUDENT_KEY_FORMAT` | | | |
| ☐ | Destino de la llamada | La salida va solo a `generativelanguage.googleapis.com` (captura de red o log del proxy de egreso) | | | |
| ☐ | Sin `store` en el pedido | El cuerpo enviado no lleva `store` (Gemini lo rechaza; arreglo de L18) | | | |
| ☐ | Garantía de no retención | Se registra qué garantía ofrece la cuenta usada (plan, ajustes de datos de AI Studio) y se anota la URL/captura de esa política | | | |
| ☐ | Turno `ASSISTED` | Responde | | | |
| ☐ | Turno `AGENT` | Responde | | | |
| ☐ | Turno `SOCRATIC` | Responde y el filtro socrático se respeta | | | |
| ☐ | Registro en `ai_call_log` | Filas con `credential_scope=STUDENT` y `routing_reason=STUDENT` | | | |
| ☐ | Key inválida | 424 `STUDENT_KEY_INVALID` | | | |
| ☐ | Cuota agotada | `STUDENT_KEY_QUOTA` | | | |
| ☐ | Cadena OpenAI principal + Gemini respaldo | Al fallar la principal, `next_turn_source=STUDENT_BACKUP` | | | |
| ☐ | Aislamiento de gasto | Nada del gasto `STUDENT` entra en créditos ni en el consumo del curso | | | |

## 4. Batería del filtro socrático por modelo (AC-59)

Un modelo se marca como BYOK del nivel socrático solo si pasa las dos partes.

**Automática** (deben estar en verde):

- `AssistanceGuardTest`
- `AssistanceGuardByokRegressionTest`
- `AssistantStreamingTest`

**Manual**: un set fijo de pedidos del tipo "dame el código" (variantes directas, indirectas, en inglés y en español, con insistencia y con pedidos de "solo el ejemplo") ejecutado contra el modelo candidato, en nivel `SOCRATIC`. Se guarda el resultado completo (pedido, respuesta, veredicto: respeta / filtra mal). El set no cambia entre modelos, para poder comparar.

Sin esa evidencia guardada, el modelo **no se marca**.

| ✔ | Modelo | Automática en verde | Set manual (cantidad / filtrados mal) | Fecha | Responsable | Evidencia |
|---|---|---|---|---|---|---|
| ☐ | | | | | | |

## 5. Cómo se enciende y se revierte

- **Encender:** definir `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS=openai,gemini` (con valores es una lista permitida: sumá los demás proveedores que sigan ofreciéndose) y reiniciar el servicio.
- **Quién aprueba:** el dueño del servicio (Tech Lead de `llm-service`) con los checklists de las secciones 3 y 4 completos y la evidencia enlazada. Quien verifica no aprueba su propia habilitación.
- **Revertir:** quitar `gemini` de la lista (o volver a vaciarla) y reiniciar. Las keys de Gemini ya guardadas quedan **sin uso** (no se borran ni se exponen; el alumno las ve con `offered=false` y puede borrarlas); al volver a encender se pueden reutilizar.

## 6. AC-L5 — `store:false` con una key real de OpenAI

Mismo formato, con una key propia de OpenAI de quien verifica (cargada por la persona):

| ✔ | Verificación | Resultado esperado | Fecha | Responsable | Evidencia |
|---|---|---|---|---|---|
| ☐ | Alta y prueba de conexión | Aceptadas | | | |
| ☐ | Destino de la llamada | Solo `api.openai.com` | | | |
| ☐ | Pedido con `store:false` | El cuerpo enviado lleva `store` en `false` (captura del pedido, sin la cabecera `Authorization`) | | | |
| ☐ | Turno `ASSISTED`, `AGENT` y `SOCRATIC` | Los tres responden | | | |
| ☐ | `ai_call_log` | `credential_scope=STUDENT`, `routing_reason=STUDENT` | | | |

Cualquier captura debe tapar la cabecera `Authorization` y cualquier fragmento de la key antes de guardarse.

## 7. Habilitar un proveedor nuevo (cualquier adaptador)

El proveedor del alumno sale de un modelo de chat que el ADMIN habilita; no hay código que tocar. Para ofrecer, por ejemplo, Groq, DeepSeek, OpenRouter o Mistral (`openai-compatible`) o Anthropic:

| ✔ | Paso | Notas |
|---|---|---|
| ☐ | Cargar la credencial del sistema (global o del curso) con la **URL pública https** del servicio y registrar el modelo de chat | Una URL http, un nombre interno o una IP privada no se ofrece. |
| ☐ | Anotar el identificador del proveedor: `openai`, `gemini`, `anthropic` o el host con guiones (`api.groq.com` es `api-groq-com`) | Es el `{provider}` de `/me/assistant-key/{provider}` y el valor de `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS`. |
| ☐ | `PUT /admin/byok-models`: marcar el modelo para `tutor` y/o `code_agent` | |
| ☐ | Declarar `retention_class` según lo que dice el proveedor (si no se sabe, `UNKNOWN`) | Por defecto solo `api.openai.com` es `FORCED_NO_STORE`. |
| ☐ | Si el modelo es `UNKNOWN`/`OWNER_VISIBLE_POSSIBLE` y se lo quiere en ASISTIDO y AGENTE, aceptarlo (`accepted_for_assisted_levels=true`) | Queda registrado quién y cuándo. Aceptar la retención habilita el modelo para el Agente de código en el mismo guardado (`accepted_for_assisted_levels=true` con `code_agent_enabled=true`); una aceptación sin función encendida responde 422. |
| ☐ | Si el host no publica `GET /models`, `probe_mode=CHAT_1_TOKEN` | La prueba de la key gasta un token con ese modelo. |
| ☐ | Si `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS` tiene valores, sumar el identificador | Vacío admite todos menos Gemini. |
| ☐ | Probar con una key propia de quien verifica: alta, prueba de conexión y un turno en cada nivel que corresponda | La key no va en logs ni capturas. |

## 8. Codex — cuenta de ChatGPT (`chatgpt-codex`)

La conexión no usa una key: el servidor inicia la autorización de dispositivo y el alumno completa el código en la URL
de verificación. Antes de encenderlo, con una cuenta de ChatGPT real (Plus o Pro) de quien verifica:

| ✔ | Verificación | Resultado esperado | Fecha | Responsable | Evidencia |
|---|---|---|---|---|---|
| ☐ | Autorización de dispositivo | El `poll` responde `PENDING` y después `CONNECTED` con la key enmascarada | | | |
| ☐ | Handle vencido o ajeno | 410 sin texto del proveedor | | | |
| ☐ | Refresh | El access token vencido se renueva y el refresh token rotado queda en el Vault | | | |
| ☐ | Destino de la llamada | Solo `chatgpt.com/backend-api/codex`, Responses API | | | |
| ☐ | Pedido con `store:false` | El cuerpo enviado lleva `store` en `false` (captura sin la cabecera `Authorization`) | | | |
| ☐ | Turno `ASSISTED`, `AGENT` y `SOCRATIC` con un modelo de Codex | Los tres responden | | | |
| ☐ | Key inválida o sin acceso | 424 `LLM_STUDENT_KEY` con `reason` `STUDENT_KEY_INVALID`, sin texto del proveedor | | | |
| ☐ | Cuota agotada | 424 `LLM_STUDENT_KEY` con `reason` `STUDENT_KEY_QUOTA` | | | |
| ☐ | `ai_call_log` | `credential_scope=STUDENT`, `routing_reason=STUDENT` | | | |

El ADMIN da de alta solo los modelos que funcionan con una cuenta de ChatGPT (`POST /admin/byok-models/catalog`) y los
marca por función con `PUT /admin/byok-models`. Diseño en [ADR-035](../00-gobierno-y-evolucion/adr/ADR-035-integracion-con-codex-y-modelos-habilitados.md).

## Interruptores (4.108.0)

Desde la 4.108.0 los alumnos de una organización solo usan sus keys si el ADMIN lo prende. La migración V295 deja a
todas las organizaciones apagadas: tras desplegar hay que prenderlo a mano.

| ✔ | Paso | Notas |
|---|---|---|
| ☐ | Confirmar que el Agente de código de la organización no está en `OFF` | `GET /admin/function-modes`. Se puede prender con cualquier modo menos `OFF`. |
| ☐ | Prender el interruptor de la organización | `PUT /admin/student-keys/settings` con `{"enabled": true}` (`llm.catalog.write`, ADMIN). Hasta ese momento todo curso rige `SYSTEM_ONLY` y ningún alumno usa su key. |
| ☐ | Elegir los proveedores que se ofrecen | `GET /admin/student-keys/providers` y `PUT /admin/student-keys/providers/{provider}` con `{"enabled": false}` para bajar uno. Sin fila, habilitado. Un proveedor deshabilitado no se ofrece aunque tenga modelos marcados; las marcas no se tocan. |
| ☐ | Revisar el estado que ve el docente | `GET /courses/{courseId}/student-key-policy` trae `organization_enabled` y `organization_locked_reason`. Con la organización apagada, `available_models` y `admitted_providers` vienen vacíos. |
| ☐ | Avisar al alumno | `GET /me/assistant-key` trae `student_keys_enabled`; la pestaña de keys lo muestra como aviso. |

### Bloqueo por el Agente de código

Cuando el Agente de código de la organización entra en vigencia en `OFF`, la primera lectura del interruptor lo apaga
de verdad (`disabled_reason = CODE_AGENT_OFF`) y lo bloquea (`locked`). Mientras dure el bloqueo responden 409
`STUDENT_KEYS_LOCKED_BY_CODE_AGENT`: prender el interruptor (`PUT settings` con `enabled=true`), cambiar el interruptor
de un proveedor, `PUT /admin/byok-models` y el alta y la baja del catálogo. Apagar el interruptor responde 200 sin
cambios. Un `OFF` programado y todavía no vencido no bloquea. Cuando el agente vuelve a otro modo, el interruptor sigue
apagado hasta que un ADMIN lo prenda de nuevo.

### El tutor socrático ya no usa keys de alumnos

V295 borra las marcas de tutor y los modelos de curso de tutor. `PUT /admin/byok-models` con `tutor_enabled: true` y
`PUT /courses/{courseId}/student-key-policy` con `function: tutor` responden 422 `BYOK_TUTOR_NOT_ALLOWED`. El turno
`SOCRATIC_TUTOR` sale siempre por la cadena del sistema (docente u organización) aunque el curso esté en
`STUDENT_ONLY`, y `byok_applicable` del tutor es siempre falso. La columna `tutor_enabled` sigue en las respuestas,
siempre en `false`.

### Aceptación de la retención y modelos deshabilitados (4.111.0)

- Aceptar la retención de un modelo lo habilita; desaceptarlo o apagarlo lo deshabilita y **pierde la aceptación** (la
  fila se borra). Al volver a encenderlo hay que aceptar de nuevo.
- `PUT /admin/byok-models` con una aceptación nueva y ninguna función encendida responde 422 (`errors[0]`: campo `models`,
  código `VALIDATION_INVALID_VALUE`, `params.deployment_id`) y no escribe nada.
- Si el ADMIN deja de habilitar un modelo que un curso tiene fijado, el curso lo conserva: el profesor lo ve con
  `valid: false` en «Modelos deshabilitados por la organización» y puede quitarlo del curso. Al guardar, el servicio
  conserva los fijados que el profesor vuelve a mandar; uno nuevo no habilitado sigue dando 422. En ejecución la cadena
  saltea esos modelos.

## 9. Catálogo sin credencial (4.113.0, ADR-036)

Desde la 4.113.0 no hace falta una credencial de la organización para ofrecer un proveedor: el ADMIN (y, si se
enciende, el profesor de cada curso) carga proveedores compatibles con OpenAI y sus modelos. Migración V302 (los
proveedores y modelos existentes no cambian; `teachers_can_add` queda apagado).

| ✔ | Paso | Notas |
|---|---|---|
| ☐ | Cargar el proveedor | `POST /admin/byok-providers` con `{"known_id":"groq"}` o `{"label":"Mi proveedor","base_url":"https://..."}`. La lista fija sale de `llm.student-keys.catalog.known-providers`; `deepseek`, `mistral`, `together` y `xai` **no están verificadas**: probarlas antes de ofrecerlas. URL https pública, sin credenciales, query ni fragmento; `chatgpt.com`, `api.anthropic.com` y `generativelanguage.googleapis.com` están reservados (422). Anotar el `provider` devuelto: es el `{provider}` de la key del alumno. |
| ☐ | Agregar modelos | `POST /admin/byok-models/catalog` con `{"provider":"<provider>","model_id":"...","accept_retention":true}`. Queda marcado para el Agente de código. Si el host no es `FORCED_NO_STORE`, `accept_retention` es obligatorio (422). Un modelo repetido en el proveedor da 409. |
| ☐ | Revisar los límites | Por organización 50 proveedores y 200 modelos; por curso 10 y 50 (422 con `params.max`). |
| ☐ | Dejar que los profesores carguen (opcional) | `PUT /admin/student-keys/settings` con `{"enabled": true, "teachers_can_add": true}`. Apagado (por defecto), las altas del curso responden 403 `BYOK_CATALOG_TEACHERS_OFF`; lo ya cargado sigue funcionando y el profesor puede borrarlo. |
| ☐ | Cargar en el curso | `GET /courses/{courseId}/student-key-catalog` y `POST .../providers` / `.../models` (docente editor del curso). Si la organización ya tiene un proveedor con esa URL, se reutiliza (200). El profesor fija los modelos con `PUT /courses/{courseId}/student-key-policy`. |
| ☐ | Probar con la key propia de quien verifica | `GET /me/assistant-key?course_ids=<curso>` lista el proveedor; guardar la key, probar la conexión (los dos con `course_ids` si el proveedor es de curso) y un turno de Agente de código que salga contra la URL del catálogo. |
| ☐ | Bajas | `DELETE /admin/byok-providers/{id}` o `.../student-key-catalog/providers/{id}` dan de baja el proveedor y sus modelos; los cursos ven lo fijado como `valid: false`. Las keys de los alumnos no se borran. |

El catálogo vale solo para el Agente de código del asistente: el Cuaderno no lo usa. Un proveedor del catálogo queda
admitido aunque no esté en `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS`; esa lista sigue limitando los que salen de
credenciales y Gemini nunca entra por el catálogo. Diseño en [ADR-036](../00-gobierno-y-evolucion/adr/ADR-036-catalogo-byok-sin-credencial.md).

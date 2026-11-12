# `/assistant/steps` — asistente por niveles (M2M)

Servicio a servicio: solo `practical-challenge-service` con el scope `llm.assistant.step` (rol `MS`), por el
gateway. Toda clave JSON es `snake_case`. Contrato 07 del plan de IA por niveles.

## `POST /api/llm/assistant/steps`

Cabeceras: `Idempotency-Key` (UUID del paso, obligatoria), `Accept-Language` (es, en, pt; solo para avisos fijos),
`X-Organization-Id` (lo inyecta el gateway).

```json
{
  "assistance": "ASSISTED",
  "messages": [
    {"role": "system", "content": "notas del cliente (no relajan las reglas)"},
    {"role": "user", "content": "¿Cómo sumo los valores del mapa?"}
  ],
  "tools": [{"name": "apply_patch", "description": "...", "parameters": {"type": "object"}}],
  "expected_solution": "solo para detectar fugas; nunca se envía al proveedor",
  "attempt_context": {"attempt_id": "...", "student_id": "...", "course_id": "...", "attempt_mode": "PRACTICE", "language": "java",
                     "turn_id": "turn-7", "student_key_mode": "STUDENT_THEN_SYSTEM"}
}
```

- `assistance`: `SOCRATIC_TUTOR` | `ASSISTED` | `AGENT`. Otro valor: 422.
- `attempt_context.attempt_mode`: `PRACTICE` | `ASSESSMENT`. Solo el valor exacto `PRACTICE` puede usar la key propia
  del alumno; cualquier otro (incluidos vacío, `null`, `EXAM` o `practice`) usa la key del sistema.
- `attempt_context.turn_id` (opcional, hasta 128 caracteres; más es 422) y `attempt_context.student_key_mode`
  (opcional: `SYSTEM_ONLY` | `STUDENT_THEN_SYSTEM` | `STUDENT_ONLY`; ausente o desconocido equivale a `SYSTEM_ONLY`).
  Ver «Key propia del alumno».
- Modelo: `ASSISTED` y `AGENT` corren por la función `CODE_AGENT` (cadena, breaker, presupuesto diario y cupos
  propios; asignable global y por curso); `SOCRATIC_TUTOR` por `TUTOR`. Sin modelo `CODE_AGENT` asignado, o con la
  fila deshabilitada, el paso responde 503 `SERVICE_UNAVAILABLE` como cuando falla la cadena del Tutor (nunca usa
  los modelos del Tutor). El contrato HTTP (ruta, request, response, SSE, errores, scopes) no cambia.
  **Aviso de despliegue:** hasta que un ADMIN asigne el modelo de `code_agent`, el agente de código queda
  deshabilitado.
- Roles: `system`, `user`, `assistant` (con `tool_calls: [{id, name, arguments}]`), `tool` (con `tool_call_id`,
  `error`). El prompt de política lo pone llm (`AssistancePromptCatalog`); los `system` del cliente se anexan como
  notas que no pueden relajarlo.
- `tools` solo se usan en `AGENT`; en los demás niveles se descartan. Una tool pedida por el modelo que el
  cliente no declaró se descarta; tope por paso `max-tool-calls` del nivel (ver «Topes por nivel»).

Respuesta 200:

```json
{
  "step_id": "step_<32 hex>",
  "content": "...",
  "code_fragments": [{"language": "java", "lines": 1, "fingerprint": "sha256:...", "normalized_fingerprint": "sha256:..."}],
  "tool_calls": [{"id": "call_1", "name": "apply_patch", "arguments": "{...}"}],
  "intent_label": "asks_how_to",
  "finish_reason": "stop | length | tool_calls | content_filter | cancelled",
  "usage": {"prompt_tokens": 812, "completion_tokens": 96, "latency_ms": 4210, "provider": "anthropic", "model": "..."},
  "provider": "anthropic",
  "model": "...",
  "credential_scope": "SYSTEM | COURSE | STUDENT"
}
```

`provider`, `model` y `credential_scope` (`SYSTEM` para la key global, `COURSE` para la del curso, `STUDENT` para la del
alumno) son aditivos y no vienen cuando el paso no llamó a un modelo (rechazo del clasificador o del filtro de entrada).

Errores (ProblemDetail): 401 (servicio o scope), 403 (delegado inválido o sin rol `MS`), 409
`LLM_REQUEST_IN_PROGRESS` si la clave sigue en curso o ya corresponde a un paso completado o cancelado, 422
(cuerpo; `messages` debe terminar en un `user` no vacío o en un `tool`, sin contar las notas `system`), 429
`Cuota diaria` con `Retry-After`, 503 `SERVICE_UNAVAILABLE` si la cadena de modelos falla, 424 `LLM_STUDENT_KEY` si
la key propia del alumno no sirve (ver «Key propia del alumno»).

Idempotencia y reintentos:

- Una clave completada devuelve la misma respuesta. Un paso que falló (503) libera la clave y la fila `FAILED`
  del registro: el reintento con la misma `Idempotency-Key` vuelve a correr y reutiliza esa fila.
- Un paso cancelado nunca queda como respuesta de su clave y su fila `CANCELLED` se conserva (es el registro de
  lo que el alumno ya vio); un reintento con esa clave responde 409, el cliente usa una clave nueva.
- El tamaño (`max-request-chars` del nivel), la huella de idempotencia y `request_hash`/`request_bytes` del
  registro cuentan también los argumentos de tools y los resultados de tools; `request_bytes` son bytes UTF-8.
- El historial que llega al proveedor (mensajes `user`, `assistant`, argumentos de tool calls y resultados de
  tools) pasa por el tope `max-context-chars` del nivel y por `SecretRedactor`, que solo quita
  literales (valores entre comillas y formas conocidas de token), no expresiones como `input("...")`.

## SSE

Con `Accept: text/event-stream` el mismo pedido devuelve eventos `step` (`{step_id}`, para poder cancelar),
`text_delta` (`text`), `tool_call` (`tool_call`, `allowed`), `usage` y `end` (`finish_reason`, `code_fragments`).

- La validación, la clave de idempotencia y la cuota se resuelven **antes** de abrir el stream: 422, 409 y 429
  (con `Retry-After`) son respuestas HTTP normales, sin eventos.
- El paso se registra para poder cancelarlo antes del evento `step`; un `DELETE` desde ese momento lo detiene.
- El texto llega en vivo desde el proveedor, filtrado por partes (`AssistantStreamGuard`):
  - la prosa sale de a una línea completa; una línea con forma de código se reemplaza por el aviso de código
    oculto;
  - un bloque de código sale recién cuando cerró y pasó por `AssistanceGuard` (tope de líneas y solución
    esperada);
  - **antes de liberar cualquier pieza** se comprueba, junto con todo lo ya emitido, contra `expected_solution`:
    como texto completo y como el código de todos los bloques juntos. Si revela la solución, en lugar de esa
    pieza sale el aviso fijo, el resto de la respuesta se descarta y el paso termina con
    `finish_reason: content_filter`.
  - Límite conocido: lo que ya salió antes de la pieza que completa la fuga no se puede retirar (una parte de la
    solución puede haber llegado), y una solución dicha con otras palabras que no coincide por texto ni por
    estructura no se detecta, igual que en JSON.
- `tool_call` sale cuando la llamada llega completa, con el mismo filtro que `tool_calls` de la respuesta JSON
  (solo `AGENT`, solo tools declaradas, tope por paso).
- `usage` lleva `prompt_tokens` y `completion_tokens` (los que suma el cliente) y además `latency_ms`, y cuando se
  conocen `provider`, `model`, `cached_tokens` y `credential_scope`.
- Un fallo después de abierto el stream llega como `event: error` con miembros de ProblemDetail (`type`,
  `title`, `status`, `detail`, `code`, `retry_after` si corresponde, `step_id` si el paso ya existía) y el campo
  `error` de la primera versión. El stream siempre se cierra después.
- Si el cliente se desconecta (timeout, error o cierre del stream) el paso se cancela y se corta la llamada al
  proveedor.
- Si el primer proveedor falla sin haber emitido nada, el respaldo usa un control y un filtro nuevos (un timeout
  del primero no impide el segundo). Si el primero ya emitió texto o tool calls, o dejó texto o un bloque sin
  cerrar, no hay segundo intento.

## `DELETE /api/llm/assistant/steps/{step_id}`

Cancela un paso en curso en esta réplica (interrumpe la llamada al proveedor). 204 si había un paso en curso de la
organización; 404 si no (también si es de otra organización); 401/403 sin servicio, scope o rol `MS`. El paso
cancelado devuelve `finish_reason: cancelled` y queda registrado como `CANCELLED` con lo que el alumno ya recibió:
el texto emitido, las huellas de sus bloques de código, las tool calls enviadas y el uso conocido. Si no llegó a
entregar nada, el paso se devuelve a la cuota diaria.

## Topes por nivel

Cada paso lee los topes de su `assistance`. `ASSISTED` y `AGENT` tienen los suyos
(`llm.assistant.levels.<assisted|agent>.*`, variables `LLM_ASSISTANT_ASSISTED_*` y `LLM_ASSISTANT_AGENT_*`);
`SOCRATIC_TUTOR` sigue con los compartidos `llm.assistant.*`. El tutor socrático (`/tutor/*`, `llm.tutor.*`) y
`LLM_PROVIDERS_DEFAULT_MAX_OUTPUT_TOKENS` no cambian.

| Tope | `ASSISTED` | `AGENT` | `SOCRATIC_TUTOR` (compartido) |
|---|---|---|---|
| `max-output-tokens` (tope de salida de la cadena TUTOR) | 2048 | 4096 | 1024 |
| `step-timeout-ms` | 60000 | 90000 | 60000 |
| `max-context-chars` (por pieza del historial) | 60000 | 120000 | 40000 |
| `max-request-chars` (todo el pedido) | 300000 | 600000 | 200000 |
| `max-messages` | 60 | 120 | 60 |
| `max-tool-calls` (solo `AGENT` corre tools) | 8 | 12 | 8 |

Precedencia: la variable del nivel (`LLM_ASSISTANT_AGENT_MAX_OUTPUT_TOKENS`), si no la compartida
(`LLM_ASSISTANT_MAX_OUTPUT_TOKENS`), si no el valor de la tabla. Un despliegue que ya fijaba la compartida
conserva su valor en los dos niveles; uno sin variables toma los nuevos valores. Las cuotas diarias
(`daily-steps.*`) ya eran por nivel y no cambian. El wire JSON no cambia: un pedido que pasa el tope de su nivel
responde el mismo 422 con `max`/`max_chars` del nivel.

## Key propia del alumno (BYOK)

El asistente usa la key propia del alumno **solo** en intentos de práctica de cursos cuya política lo habilita
(`/courses/{id}/student-key-policy`). Todo lo demás es igual: prompt, tools, filtro de salida, clasificador (con la key
del sistema), topes por paso y cuotas diarias de pasos. Sin política el comportamiento es el de siempre y la respuesta
solo suma los campos aditivos.

La key del alumno se usa únicamente si se cumplen **todas** estas condiciones:

1. dominio del asistente y `assistance` `ASSISTED` o `AGENT` (`SOCRATIC_TUTOR` siempre usa el sistema);
2. `attempt_mode` exactamente `PRACTICE` (`ASSESSMENT` y todo lo demás, el sistema);
3. `turn_id` no vacío;
4. `student_key_mode` `STUDENT_THEN_SYSTEM` o `STUDENT_ONLY`, congelado por Prácticos;
5. el curso tiene hoy una política con modo de práctica distinto de `SYSTEM_ONLY` (borrarla o pasarla a `SYSTEM_ONLY`
   corta la key propia para el turno siguiente);
6. el alumno tiene una key usable de un proveedor fijado por el curso (gana la de menor posición). Una key que falló por
   cuota se reintenta pasado `llm.student-keys.quota-cooldown`.

**La credencial queda fija por turno.** El primer paso de un `turn_id` decide y lo guarda; los pasos siguientes del
mismo turno usan lo guardado aunque la política o la key hayan cambiado. Si la key del turno ya no existe, el paso
responde `STUDENT_KEY_REQUIRED`: nunca pasa al sistema a mitad de un turno. Si las condiciones 1 a 4 no se cumplen no
se escribe nada.

La llamada usa el modelo que el curso fijó para ese proveedor y la key del alumno. No usa créditos de la plataforma ni
`IndividualBudgetInvocation`, no tiene respaldo dentro del turno y el proveedor recibe `"store": false`
(OpenAI y Gemini; Anthropic no se admite). Al terminar bien la key queda `ACTIVE` con su último uso.

**Errores.** ProblemDetail 424, `code` `LLM_STUDENT_KEY`, con `reason` (`STUDENT_KEY_REQUIRED`, `STUDENT_KEY_INVALID`,
`STUDENT_KEY_QUOTA`, `STUDENT_KEY_FAILED`) y `fallback_next_turn` (booleano) como miembros de primer nivel; el detalle
es genérico y nunca lleva texto del proveedor. Nunca es 429. `fallback_next_turn` es `true` si el modo del turno es
`STUDENT_THEN_SYSTEM`: el turno siguiente vuelve a decidir y puede usar el sistema; con `STUDENT_ONLY` es `false` y el
turno siguiente repite el error de la key. Una key rechazada (`INVALID`) o sin cuota (`QUOTA`) queda `FAILING`; una falla
del proveedor o un timeout (`FAILED`) solo se anota y la key sigue `ACTIVE`. En SSE el evento `error` lleva los mismos
`status` (424), `code`, `reason` y `fallback_next_turn`.

`GET /api/llm/assistant/student-key-mode?course_id=` (M2M, mismo guard que `/assistant/steps`: rol `MS` y scope
`llm.assistant.step`) devuelve el modo de práctica vigente del curso para que Prácticos lo congele al abrir el intento.

## Caché de prompt del proveedor

Lo que llega al proveedor empieza siempre igual en todos los pasos de un intento: el prompt de sistema del nivel
(texto fijo + modo del intento + lenguaje + notas `system` del cliente, sin fechas, ids ni orden aleatorio) y las
tools ordenadas por nombre. Después va el historial, que solo crece. Así el prefijo se puede servir de la caché
de prompt del proveedor entre pasos de un turno y entre turnos.

| Proveedor | Qué se hace | `cached_tokens` |
|---|---|---|
| Anthropic | `cache_control: ephemeral` en el bloque de sistema (o en la última tool si no hay sistema), ya existente. | `cache_read_input_tokens` |
| OpenAI (`api.openai.com`) | Caché automática por prefijo; además se envía `prompt_cache_key` = `tpi-assistant-` + 32 hex de SHA-256 de `nivel\|attempt_id` (estable por intento y nivel, sin revelar el id). | `usage.prompt_tokens_details.cached_tokens` |
| Otros OpenAI-compatibles (Groq, OpenRouter, ...) | Solo el prefijo estable. No se envía `prompt_cache_key`: algunos hosts rechazan campos desconocidos con 400. | `prompt_tokens_details.cached_tokens`; si falta, `usage.cached_tokens` o `usage.prompt_cache_hit_tokens` |
| Gemini | Caché implícita por prefijo; no se crean `cachedContents` explícitos. | `usageMetadata.cachedContentTokenCount` |

`cached_tokens` aparece en `usage` (JSON y evento `done` del SSE) y en el registro (`assistant_step.cached_tokens`)
solo cuando el proveedor lo informa.

## Reglas

- Filtro de salida por nivel (`AssistanceGuard`): `ASSISTED`/`AGENT` dejan pasar bloques con tope
  `llm.assistant.max-block-lines`; `expected_solution` se detecta siempre. `asks_solution` no corta en
  `ASSISTED`/`AGENT`; la etiqueta se devuelve siempre.
- Cuota persistente por alumno, nivel y día (`assistant_usage_daily`): `llm.assistant.daily-steps.*`. Las
  propiedades `llm.assistant.*` y sus valores por defecto están en `application.yml` y en `.env.example`.
- La intención se clasifica una vez por turno del alumno; los pasos que solo traen resultados de tools no
  vuelven a llamar al clasificador.
- Un paso fallido se registra como `FAILED` con `finish_reason: error`.
- Registro (`assistant_turn`, `assistant_step`, `assistant_tool_call`): hashes y tamaños, sin contenido. Ver ADR-033.
- Economía: dominio `assistant` en `ai_call_log`; presupuesto individual por el mismo camino del tutor
  (operación lógica `assistant.step`).

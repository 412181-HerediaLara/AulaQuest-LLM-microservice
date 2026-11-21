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
- `attempt_context.attempt_mode`: string abierto (OpenAPI 4.78.0 no lo limita con un `enum`); valores conocidos
  `PRACTICE` y `ASSESSMENT`. Solo el valor exacto `PRACTICE` puede usar la key propia del alumno; cualquier otro
  (incluidos vacío, `null`, `EXAM` o `practice`) usa la key del sistema.
- `attempt_context.token_cap` (opcional, entero >= 1; ausente o `null` = sin tope; menor que 1 es 422 con campo
  `attempt_context.token_cap`): tope de tokens del nivel de este paso en este intento, congelado por Prácticos. Ver
  «Tope de tokens por desafío».
- `attempt_context.turn_id` (opcional, hasta 128 caracteres; más es 422) y `attempt_context.student_key_mode`
  (opcional: `SYSTEM_ONLY` | `STUDENT_THEN_SYSTEM` | `STUDENT_ONLY`; ausente o desconocido equivale a `SYSTEM_ONLY`).
  Ver «Key propia del alumno». Es el modo que Prácticos congeló al abrir el intento, pero el servicio puede aflojarlo
  en vivo (desde el turno siguiente; OpenAPI 4.111.0, ADR-034 decisión 28), según el modo de práctica que el curso
  tiene hoy:
  - 1.1 congelado `STUDENT_ONLY` y curso hoy en `STUDENT_THEN_SYSTEM`: el turno se trata como `STUDENT_THEN_SYSTEM`
    (cae a la key del docente u organización si la del alumno no sirve);
  - 1.2 congelado `STUDENT_THEN_SYSTEM` y curso hoy en `STUDENT_ONLY`: se mantiene `STUDENT_THEN_SYSTEM`; nunca se
    endurece en vivo;
  - 1.3 congelado `SYSTEM_ONLY` y curso hoy en `STUDENT_*`: se mantiene `SYSTEM_ONLY`; no se empieza a cobrar a la key
    del alumno;
  - 1.4 curso hoy en `SYSTEM_ONLY`, sin política o con el interruptor de la organización apagado: sin cambios (la
    cadena no usa keys de alumnos);
  - 1.5 rige desde el turno siguiente: un turno con credencial ya fijada (`turn_id` existente) conserva su decisión.
  El modo se calcula una sola vez, al admitir el paso (`AssistantStepService.admit`, vía
  `StudentKeyLiveMode.effective`), así que la regla de arriba, la cadena y el ruteo ven el mismo valor; al
  aflojar se registra `event=student_key_mode_relaxed frozen=STUDENT_ONLY live=STUDENT_THEN_SYSTEM course=<id>
  attempt=<id>`. `turn_id` sigue siendo obligatorio con un modo de alumno congelado. El contrato HTTP no cambia.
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
  "usage": {"prompt_tokens": 812, "completion_tokens": 96, "latency_ms": 4210, "provider": "anthropic", "model": "...",
            "classifier_prompt_tokens": 120, "classifier_completion_tokens": 8},
  "provider": "anthropic",
  "model": "...",
  "credential_scope": "SYSTEM | COURSE | STUDENT",
  "guard_action": "NONE | TRIMMED | SOLUTION_HIDDEN",
  "skipped_keys": [{"provider": "openai", "reason": "failing"}]
}
```

`provider`, `model` y `credential_scope` (`SYSTEM` para la key global, `COURSE` para la del curso, `STUDENT` para la del
alumno) son aditivos y no vienen cuando el paso no llamó a un modelo (rechazo del clasificador o del filtro de entrada).
`usage.classifier_prompt_tokens` y `usage.classifier_completion_tokens` son los tokens del clasificador de intención de
este paso (0 si no corrió, es decir en los pasos que continúan un turno). `skipped_keys` lista las keys del alumno que se
saltearon al decidir el turno (`provider` y `reason`: `provider_not_admitted`, `no_model_for_function`, `suspended`,
`failing` o `quota_cooldown`); no viene si no hubo y nunca incluye la key ni su máscara.

Errores (ProblemDetail): 401 (servicio o scope), 403 (delegado inválido o sin rol `MS`), 409
`LLM_REQUEST_IN_PROGRESS` si la clave sigue en curso o ya corresponde a un paso completado o cancelado, 422
(cuerpo; `messages` debe terminar en un `user` no vacío o en un `tool`, sin contar las notas `system`), 429
`Cuota diaria` con `Retry-After`, 503 `SERVICE_UNAVAILABLE` si la cadena de modelos falla, 424 `LLM_STUDENT_KEY` si
la key propia del alumno no sirve (ver «Key propia del alumno»). Con la key del alumno y sin `turn_id`, 422 con campo
`attempt_context.turn_id`: nunca cae a la key del sistema en silencio. Además del 409 de idempotencia, otras tres familias
de 409 que se distinguen por `code` (ver «Tope de tokens por desafío», «Compuerta de función» y «Clasificador de
intención»).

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

### `guard_action`

Qué hizo el filtro de salida con la respuesta del paso (aditivo; se guarda también en `llm.assistant_step.guard_action`,
V236, nullable para los pasos anteriores). Sirve para armar el perfil de uso de IA del alumno; el filtro no cambia.

- `NONE`: la respuesta llegó sin cambios. También en un paso rechazado por el clasificador o por el filtro de
  entrada (no hubo llamada al modelo).
- `TRIMMED`: se enmascaró código (bloques largos y, en `ASSISTED` y `SOCRATIC_TUTOR`, líneas con forma de código; en `AGENT` solo bloques por encima del tope de líneas).
- `SOLUTION_HIDDEN`: la respuesta revelaba `expected_solution` y se reemplazó por el aviso fijo.

Precedencia si ocurren varias: `SOLUTION_HIDDEN` > `TRIMMED` > `NONE`. En SSE viene en el evento `end`.

## SSE

Con `Accept: text/event-stream` el mismo pedido devuelve eventos `step` (`{step_id}`, para poder cancelar),
`text_delta` (`text`), `tool_call` (`tool_call`, `allowed`), `usage` y `end` (`finish_reason`, `code_fragments`, `intent_label` si lo hay, `guard_action`).

- La validación, la clave de idempotencia y la cuota se resuelven **antes** de abrir el stream: 422, 409 y 429
  (con `Retry-After`) son respuestas HTTP normales, sin eventos.
- El paso se registra para poder cancelarlo antes del evento `step`; un `DELETE` desde ese momento lo detiene.
- El texto llega en vivo desde el proveedor, filtrado por partes (`AssistantStreamGuard`):
  - la prosa sale de a una línea completa; en `ASSISTED` y `SOCRATIC_TUTOR` una línea con forma de código se
    reemplaza por el aviso de código oculto; en `AGENT` no (escribe código y configuración también en prosa: sus
    bloques mantienen el tope de líneas y la comparación con `expected_solution` sigue igual);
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
  conocen `provider`, `model`, `cached_tokens` y `credential_scope`, y siempre los tokens del clasificador
  (`classifier_prompt_tokens`, `classifier_completion_tokens`) y `skipped_keys` si hubo.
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
| `max-output-tokens` (tope de salida de la cadena TUTOR) | 4096 | 4096 | 4096 |
| `step-timeout-ms` | 60000 | 90000 | 60000 |
| `max-context-chars` (por pieza del historial) | 60000 | 120000 | 40000 |
| `max-request-chars` (todo el pedido) | 300000 | 600000 | 200000 |
| `max-messages` | 200 | 200 | 200 |
| `max-tool-calls` (solo `AGENT` corre tools) | 8 | 12 | 8 |

Precedencia: la variable del nivel (`LLM_ASSISTANT_AGENT_MAX_OUTPUT_TOKENS`), si no la compartida
(`LLM_ASSISTANT_MAX_OUTPUT_TOKENS`), si no el valor de la tabla. Un despliegue que ya fijaba la compartida
conserva su valor en los dos niveles; uno sin variables toma los nuevos valores. Las cuotas diarias
(`daily-steps.*`) ya eran por nivel y no cambian. El wire JSON no cambia: un pedido que pasa el tope de su nivel
responde 422: si pasa `max-messages`, `VALIDATION_TOO_LONG` sobre `messages` con `max` y `count`; si pasa
`max-request-chars`, `VALIDATION_INVALID_VALUE` sobre `messages` con `max_chars` y `chars`; un `messages` vacío o que no
termina en un turno responde `VALIDATION_INVALID_VALUE` con `max`.

## Key propia del alumno (BYOK)

El asistente usa la key propia del alumno **solo** en intentos de práctica de cursos cuya política lo habilita
(`/courses/{id}/student-key-policy`). Todo lo demás es igual: prompt, tools, filtro de salida, clasificador (con la key
del sistema), topes por paso y cuotas diarias de pasos. **Sin política, todo igual que hoy**: no hay flag; la
activación es por datos y la respuesta solo suma los campos aditivos.

La key del alumno se usa únicamente si se cumplen **todas** estas condiciones:

1. dominio del asistente (los tres niveles: `SOCRATIC_TUTOR`, `ASSISTED` y `AGENT`; cada uno usa el modelo que el curso
   fijó para su función, `tutor` o `code_agent`);
2. `attempt_mode` exactamente `PRACTICE` (`ASSESSMENT` y todo lo demás, el sistema);
3. `turn_id` no vacío (sin él y con el modo en 4, el paso responde 422 y no se elige ninguna key);
4. `student_key_mode` `STUDENT_THEN_SYSTEM` o `STUDENT_ONLY`, congelado por Prácticos;
5. el curso tiene hoy una política con modo de práctica distinto de `SYSTEM_ONLY` (borrarla o pasarla a `SYSTEM_ONLY`
   corta la key propia para el turno siguiente);
6. el alumno tiene una key usable.

**Proveedor de la key.** El proveedor no es una lista fija: son los modelos de chat que el ADMIN habilitó en
`/admin/byok-models`, de cualquier adaptador (`openai-compatible` con su host, `gemini`, `anthropic`). Cada proveedor
tiene un identificador estable y apto para URL: `openai` (`api.openai.com`), `gemini`, `anthropic` o, para otro servicio
compatible, su host con lo que no sea letra o dígito pasado a guion (`api.groq.com` es `api-groq-com`; un host largo se
corta y lleva un hash; máximo 32 caracteres). La URL de la llamada es siempre la del despliegue del ADMIN; el alumno no
manda ninguna.

**Principal y respaldo.** El alumno carga hasta una key por proveedor admitido y las ordena con
`PUT /api/llm/me/assistant-key/order`: la primera es la principal (`priority` 1) y la segunda el respaldo (`priority`
2). Al empezar el turno la cadena se evalúa una sola vez, en ese orden: se saltea (y se informa en `skipped_keys`) la
key cuyo proveedor el curso no admite (`provider_not_admitted`), la que no tiene un modelo fijado y habilitado por el
ADMIN para la función del nivel (`no_model_for_function`), la suspendida (`suspended`), la que falló y no se prueba sola
(`failing`) y la que no tiene cuota mientras dura la espera `llm.student-keys.quota-cooldown` (`quota_cooldown`). Si
ninguna sirve, `STUDENT_THEN_SYSTEM` usa la key del sistema y `STUDENT_ONLY` responde 424. Una key suspendida (5 fallas
seguidas por defecto) sale de la cadena hasta que el alumno la rota o la prueba con éxito.

**Retención del modelo.** Cada modelo habilitado declara una `retention_class` (`FORCED_NO_STORE`,
`NOT_VISIBLE_TO_OWNER`, `OWNER_VISIBLE_POSSIBLE`, `UNKNOWN`; por defecto `FORCED_NO_STORE` solo en `api.openai.com` y
`UNKNOWN` en el resto). Un modelo `UNKNOWN` u `OWNER_VISIBLE_POSSIBLE` solo atiende al tutor socrático con la key del
alumno, salvo que el ADMIN lo haya aceptado para `ASSISTED` y `AGENT` (`accepted_for_assisted_levels`, con quién y
cuándo). Si no, la key se saltea con `skipped_keys[].reason = retention_not_allowed`: `STUDENT_THEN_SYSTEM` cae a la
plataforma y `STUDENT_ONLY` responde 424 `STUDENT_KEY_RETENTION_NOT_ALLOWED`.

**Solo la falla del proveedor cuenta contra la key.** El rechazo, la cuota, la caída o el error de transporte del
proveedor marcan la key y suman a su racha de fallas. Un error interno, un tope de presupuesto o de plazo, el guardrail
de la respuesta, una cancelación o la compuerta de la función no la tocan: el paso falla como fallaría sin key propia.

**La credencial queda fija por turno.** El primer paso de un `turn_id` decide y lo guarda; los pasos siguientes del
mismo turno usan lo guardado aunque la política o el estado de la key hayan cambiado. Si la key del turno ya no existe
responde `STUDENT_KEY_REQUIRED`, y si se rotó o se borró entre dos pasos del mismo turno, `STUDENT_KEY_CHANGED`: nunca
pasa al sistema a mitad de un turno. Si las condiciones 1 a 4 no se cumplen no se escribe nada.

La llamada usa el primero utilizable de los modelos que el curso fijó para ese proveedor y función (la política admite
varios, en orden de prioridad; ver el `PUT` de `/courses/{id}/student-key-policy`), y la key del alumno. Solo entra a la llamada si
el host del proveedor está en la lista permitida y con el endpoint fijo del catálogo; no usa créditos de la plataforma ni
`IndividualBudgetInvocation`, no tiene respaldo dentro del turno y `api.openai.com` recibe `"store": false`. Al terminar bien
la key queda `ACTIVE` con su último uso. `store:false` solo se manda a `api.openai.com`, donde está documentado; a los
demás hosts no se les manda. Gemini no está admitido por defecto (`llm.student-keys.admitted-providers` vacío admite
todos menos `gemini`; con valores es una lista permitida).

**Destino de la llamada.** Solo https (http únicamente con `llm.student-keys.allow-insecure-http=true`, solo
desarrollo y tests); se rechazan los nombres internos, las IP literales no públicas y los hosts que resuelven a loopback, redes
privadas, link-local o metadatos (se revisa en cada llamada, sobre las direcciones que resuelve el host); las
redirecciones no se siguen. Si se configura `llm.student-keys.allowed-hosts`, además el host tiene que estar en la lista.

**Codex.** El proveedor `chatgpt-codex` (cuenta de ChatGPT del alumno) se conecta por autorización de dispositivo
iniciada por el servidor (`/me/assistant-key/chatgpt-codex/device-authorization` y su `poll`), no cargando una key. Una
vez conectado se comporta como una key más: sus tokens viven en el Vault, el refresh se serializa por credencial y toda
llamada usa la Responses API con `store: false`. Tampoco entra por defecto: hay que listarlo en `llm.student-keys.admitted-providers`. Diseño en
[ADR-035](../00-gobierno-y-evolucion/adr/ADR-035-integracion-con-codex-y-modelos-habilitados.md).

**Errores.** ProblemDetail 424, `code` `LLM_STUDENT_KEY`, con estos miembros de primer nivel:

- `reason`: `STUDENT_KEY_REQUIRED`, `STUDENT_KEY_INVALID`, `STUDENT_KEY_QUOTA`, `STUDENT_KEY_FAILED`,
  `STUDENT_KEY_CHANGED`, `STUDENT_KEY_SUSPENDED` (el curso exige key propia y la única usable está suspendida) o
  `STUDENT_KEY_RETENTION_NOT_ALLOWED` (el modelo del curso no puede usarse con tu key en ese nivel);
- `next_turn_source`: qué se usará en el turno siguiente, calculado con la misma regla que ese turno va a usar:
  `STUDENT_PRIMARY`, `STUDENT_BACKUP`, `SYSTEM` o `NONE` (el asistente queda cortado hasta que el alumno arregle su key);
- `skipped_keys`: las keys saltadas, como arriba.

El detalle es genérico y nunca lleva texto del proveedor. Nunca es 429. Una key rechazada (`INVALID`) o sin cuota
(`QUOTA`) queda `FAILING`; una falla del proveedor o un timeout (`FAILED`) solo se anota y la key sigue `ACTIVE`. En SSE
el evento `error` lleva los mismos `status` (424), `code`, `reason`, `next_turn_source` y `skipped_keys`.

`GET /api/llm/assistant/student-key-mode?course_id=` (M2M, mismo guard que `/assistant/steps`: rol `MS` y scope
`llm.assistant.step`) devuelve el modo de práctica que rige hoy para que Prácticos lo congele al abrir el intento
(`practice_mode`), el configurado por el docente (`configured_practice_mode`) y, por nivel, si la función admite la key
del alumno (`levels[].byok_applicable`, con `reason`). Si la función está apagada o en `TEACHER_KEY_ONLY` en todos los
niveles, `practice_mode` es `SYSTEM_ONLY`: ofrecer la key propia sería inútil, porque el asistente respondería 409.
`GET /api/llm/me/assistant-key/courses?course_ids=` le dice al alumno, por curso y por nivel, qué key se usaría hoy y
suma `byok_applicable` por nivel y `byok_available` por curso (sin key propia posible no hay `admitted_providers`).

**409 de la compuerta de función.** Los códigos no cambian (`LLM_FUNCTION_DISABLED`, `LLM_FUNCTION_TEACHER_KEY_ONLY`,
`LLM_FUNCTION_MODERATOR_UNAVAILABLE`); el `detail` explica qué pasa y quién lo arregla, y `params` trae `function`
(`tutor` o `code_agent`) y `mode` (`OFF`, `TEACHER_KEY_ONLY` o `MODERATOR`).

## Tope de tokens por desafío

Prácticos manda en `attempt_context.token_cap` el tope de tokens del nivel de este paso para este intento. Se compara
contra lo consumido por (`attempt_id`, `assistance`): la suma de los tokens del modelo y del clasificador de todos los
pasos de ese intento en ese nivel, en cualquier estado, y **solo cuando el paso empieza un turno** (los pasos que
continúan un turno ya empezado no se cortan a la mitad). Si ya llegó al tope, 409 `LLM_ASSISTANT_TOKEN_CAP_REACHED` con
`reason` `CHALLENGE_TOKEN_CAP_REACHED`, `used_tokens`, `cap_tokens` y `assistance`. Vale para cualquier key (del alumno,
del curso o del sistema) y no tiene respaldo. Ausente o `null` = sin tope.

## Compuerta de función

Antes de elegir la key, en cada paso (también en turnos ya fijados), se evalúa el modo que el ADMIN dio a la función del
nivel (`tutor` para `SOCRATIC_TUTOR`, `code_agent` para `ASSISTED` y `AGENT`) en
`/api/llm/admin/function-modes`. `OFF`: 409 `LLM_FUNCTION_DISABLED`, con cualquier key. `TEACHER_KEY_ONLY`: 409
`LLM_FUNCTION_TEACHER_KEY_ONLY` en el dominio del asistente. Si el moderador (`moderator`) está en `OFF` o no tiene
modelo, 409 `LLM_FUNCTION_MODERATOR_UNAVAILABLE` para el tutor y el agente de código. Los tres llevan `function`. Sin fila
de modo rige `ORGANIZATION`: todo como hoy (503 si la función no tiene modelo). Ninguno marca la key del alumno como
fallida.

## Clasificador de intención

El clasificador corre una vez por turno, con la key del sistema, y comparte con el paso un solo contador de tokens por
nivel. En `SOCRATIC_TUTOR`, si no puede correr por presupuesto, caída o timeout, el paso se corta antes de llamar al
modelo con 409 `LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE` (`reason` `ASSISTANT_CLASSIFIER_UNAVAILABLE`, `assistance`
`SOCRATIC_TUTOR`); una respuesta ilegible o de baja confianza **no** corta: el paso sigue como otra intención y con el
filtro de salida. En `ASSISTED` y `AGENT` el paso sigue sin clasificar (etiqueta heurística, tokens del clasificador en
0). No marca la key del alumno como fallida y no tiene respaldo.

**Orden de la admisión.** Validación → idempotencia → compuerta de función → tope (si el paso empieza turno) → filtro de
entrada → cuota diaria → clasificador. Todo ocurre antes de abrir el stream: tope, compuerta y clasificador llegan como
respuesta HTTP normal, nunca como evento SSE. Un fallo posterior a la cuota la devuelve y libera la clave de idempotencia.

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

El agente de código (`code_agent`) admite la key personal del docente activada para el curso, con la misma política de disponibilidad y respaldo que el Tutor. En `TEACHER_KEY_ONLY` el turno sale, en este orden, con la key del alumno (si la política de keys de alumnos del curso la admite), con la key del docente y, solo si la política tiene respaldo, con la organización; sin ninguna responde 409 `LLM_FUNCTION_TEACHER_KEY_ONLY`. Con `STUDENT_ONLY` y sin key del alumno que sirva responde 424 `LLM_STUDENT_KEY` y no pasa al docente. Un fallo del proveedor a mitad de un paso no se reintenta con otra key: falla el paso y el turno siguiente vuelve a elegir. El nivel `SOCRATIC_TUTOR` con el tutor en `TEACHER_KEY_ONLY` sigue cortado en la admisión.

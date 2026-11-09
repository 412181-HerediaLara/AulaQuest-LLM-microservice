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
  "attempt_context": {"attempt_id": "...", "student_id": "...", "course_id": "...", "attempt_mode": "PRACTICE", "language": "java"}
}
```

- `assistance`: `SOCRATIC_TUTOR` | `ASSISTED` | `AGENT`. Otro valor: 422.
- Roles: `system`, `user`, `assistant` (con `tool_calls: [{id, name, arguments}]`), `tool` (con `tool_call_id`,
  `error`). El prompt de política lo pone llm (`AssistancePromptCatalog`); los `system` del cliente se anexan como
  notas que no pueden relajarlo.
- `tools` solo se usan en `AGENT`; en los demás niveles se descartan. Una tool pedida por el modelo que el
  cliente no declaró se descarta; tope por paso `llm.assistant.max-tool-calls`.

Respuesta 200:

```json
{
  "step_id": "step_<32 hex>",
  "content": "...",
  "code_fragments": [{"language": "java", "lines": 1, "fingerprint": "sha256:...", "normalized_fingerprint": "sha256:..."}],
  "tool_calls": [{"id": "call_1", "name": "apply_patch", "arguments": "{...}"}],
  "intent_label": "asks_how_to",
  "finish_reason": "stop | length | tool_calls | content_filter | cancelled",
  "usage": {"prompt_tokens": 812, "completion_tokens": 96, "latency_ms": 4210, "provider": "anthropic", "model": "..."}
}
```

Errores: 401 (servicio o scope), 403 (delegado inválido), 422 (cuerpo), 429 `Cuota diaria` con `Retry-After`,
503 `SERVICE_UNAVAILABLE` si la cadena de modelos falla (la clave de idempotencia se libera).

## SSE

Con `Accept: text/event-stream` el mismo pedido devuelve eventos `step` (`{step_id}`, extra, para poder cancelar),
`text_delta`, `tool_call` (`allowed`), `usage` y `end` (`finish_reason`, `code_fragments`). La respuesta se filtra
completa antes de emitir (el filtro anti-fuga necesita bloques de código enteros), así que los deltas se cortan de
la respuesta ya filtrada.

## `DELETE /api/llm/assistant/steps/{step_id}`

Cancela un paso en curso en esta réplica (interrumpe la llamada al proveedor). 204 si había un paso en curso de la
organización; 404 si no. El paso cancelado devuelve `finish_reason: cancelled` y queda registrado como `CANCELLED`.

## Reglas

- Filtro de salida por nivel (`AssistanceGuard`): `ASSISTED`/`AGENT` dejan pasar bloques con tope
  `llm.assistant.max-block-lines`; `expected_solution` se detecta siempre. `asks_solution` no corta en
  `ASSISTED`/`AGENT`; la etiqueta se devuelve siempre.
- Cuota persistente por alumno, nivel y día (`assistant_usage_daily`): `llm.assistant.daily-steps.*`.
- Registro (`assistant_turn`, `assistant_step`, `assistant_tool_call`): hashes y tamaños, sin contenido. Ver ADR-032.
- Economía: dominio `assistant` en `ai_call_log`; presupuesto individual por el mismo camino del tutor
  (operación lógica `assistant.step`).

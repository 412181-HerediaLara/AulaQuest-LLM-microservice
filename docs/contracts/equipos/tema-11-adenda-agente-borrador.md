# Adenda BORRADOR — Menciones al @agente desde el chat (Tema 07 ↔ Tema 11)

> **Reemplazada el 2026-10-22:** las menciones del canal del curso pasan a eventos
> (`CHAT_AGENT_MENTIONED` en `chat.events` → `AGENT_MENTION_RESOLVED` en `llm.events`, AsyncAPI 9.11.0). Ver
> [registro](../../registro/2026-10-22-agente-chat-y-foros.md). Este borrador queda como antecedente del
> camino HTTP, que sigue por compatibilidad.

> **Estado: BORRADOR para la sesión con Tema 11 (`chat-service`). No es contrato.** No modifica el
> [OpenAPI](../llm-service.openapi.yaml) ni el [AsyncAPI](../llm-service.asyncapi.yaml) publicados,
> ni el [contrato con Tema 11](tema-11-chat.md). `POST /api/llm/v1/agent/mentions` sigue en el
> grupo B de [COBERTURA-DE-CONTRATOS](../COBERTURA-DE-CONTRATOS.md) (construido, sin contrato
> acordado). Todo lo marcado **(a confirmar con Tema 11)** es propuesta de Tema 07.
>
> - **Fecha:** 2026-10-04
> - **Origen:** Taiga #4048 (adenda), con los puntos que dejó abiertos HU #4053 (LLM-S18-H02,
>   "El agente no responde a bots"): #4055, #4056 y #4060.
> - **Decide:** sesión de integración Tema 07 ↔ Tema 11.

## 1. Identidad de quien menciona (#4060)

### Ampliación económica opt-in (2026-10-21; pendiente de integración con Tema 11)

No se transforma esta adenda en un contrato acordado ni se agrega una ruta nueva a OpenAPI.
En cohortes ENFORCE con AGENT_MENTION explícito, la asistencia del alumno exige servicio confiable,
scope, UUID funcional real y membresía de Courses. La delegación, si existe, debe coincidir.
Workbench y la identidad tolerante histórica no acreditan un pagador financiero.
La exención docente exige pertenencia docente activa verificable por Courses antes del replay,
incluso si el control legacy global sigue en observación. Cambiar solo sender_role no permite
evitar el saldo del alumno. Esto no amplía roles/scopes ni habilita la identidad de workbench.

La admisión precede a embeddings y generación; la moderación de seguridad queda fuera del saldo
del alumno. El replay financiero verifica servicio, alumno, cohorte y fingerprint íntegro;
identidad cambiada o fila histórica ambigua responde 409 operation_unavailable sin nuevo despacho.
Un rechazo económico persistido no es la cuota operativa que se renueva al día siguiente.

Errores financieros: 429 ai_balance_exhausted; 503 ai_pricing_unavailable/dependency_unavailable;
409 operation_unavailable. Son ProblemDetail con campo error, distintos del 429 LOOP_SUSPECTED.
No convertirlos en respuesta pedagógica exitosa. Activación requiere coordinación del consumidor;
OFF conserva el recorrido previo descrito abajo, sin afirmar que sus reglas históricas son financieras.

Fuera del recorrido económico opt-in, `llm-service` confía en el `sender_role` del cuerpo:
cualquier servicio con un token válido
puede declarar `"student"` por un bot. Ya está construido el control, **apagado**
(`LLM_AGENT_ENFORCE_GATEWAY_IDENTITY=false`: solo deja un WARN con la discrepancia). Para
encenderlo hace falta acordar:

| # | Propuesta | Estado |
|---|---|---|
| A-1 | `chat-service` llama como principal de **servicio**: `X-Principal-Type: service`, `X-Service-Id: chat-service`. | (a confirmar con Tema 11) |
| A-2 | Scope nuevo **`llm.agent.mention`** en `X-Service-Scopes`, distinto de `llm.moderation.decide`. | (a confirmar con Tema 11 y Tema 01) |
| A-3 | El usuario real que escribió el mensaje va en **`X-Delegated-User`** (UUID) y su rol de plataforma en **`X-User-Roles`** (`STUDENT`/`ALUMNO` o `TEACHER`/`DOCENTE`/`PROFESSOR`). | (a confirmar con Tema 11 y Tema 01) |
| A-5 | `cohort_id` viaja en el cuerpo y `llm-service` no puede verificar que el usuario real pertenezca a esa cohorte (#4043: el RAG ya filtra por cohorte; falta saber que es la del usuario). ¿`chat-service` garantiza que el hilo es de esa cohorte, o el Gateway propaga las cohortes del usuario? | (a confirmar con Tema 11 y Tema 02) |
| A-4 | Con el control encendido: llamador que no es `chat-service` con el scope → `401`; `sender_role` que no coincide con el rol real, o sin `X-Delegated-User` → `204` (descarte silencioso, igual que un bot). | Propuesta de Tema 07 |

## 2. Qué se considera mención (#4055)

`llm-service` neutraliza en su respuesta `@agente`/`@agent`, la arroba de ancho completo (U+FF20)
o pequeña (U+FE6B), y caracteres invisibles entre la arroba y el nombre (U+200B–U+200D, U+2060,
U+FEFF), y marca `suppress_reply_events: true`.

| # | Pregunta | Estado |
|---|---|---|
| M-1 | ¿El parser de menciones de `chat-service` reconoce alguna de esas variantes, u otra que no esté en la lista? | (a confirmar con Tema 11) |
| M-2 | ¿`chat-service` respeta `suppress_reply_events` y no dispara una mención nueva con esa respuesta? | (a confirmar con Tema 11) |

## 3. Pausa por bucle (#4056)

Más de 3 menciones en 10 s en el mismo hilo → `429` ProblemDetail con `code: LOOP_SUSPECTED` y
`thread_id`. El hilo queda pausado hasta pasar **10 minutos sin menciones**; las rechazadas
cuentan, así que un bucle que insiste sigue pausado.

| # | Pregunta | Estado |
|---|---|---|
| P-1 | ¿Qué muestra `chat-service` en el hilo ante el `429 LOOP_SUSPECTED`? (¿aviso al docente?) | (a confirmar con Tema 11) |
| P-2 | ¿10 minutos es un enfriamiento aceptable? Es configurable (`llm.agent.circuit-breaker.open-cooldown-seconds`). | (a confirmar con Tema 11) |

## 4. Reintentos con el mismo `message_id` (#6686)

`llm-service` procesa cada `message_id` una sola vez. Un reintento recibe el resultado guardado sin
volver a consultar el RAG, descontar cuota ni invocar el modelo: la misma respuesta y citas, el
mismo `400` de guardarraíl o el mismo `429` de cuota (este último solo durante el mismo día UTC;
después la mención se procesa de nuevo). El reintento se contesta antes del control de bucle, así
que no consume la ventana del hilo. Si el mismo `message_id` llega desde otra cohorte, se procesa de
cero y nunca se devuelve la respuesta ajena.

Si el reintento llega mientras el primer pedido todavía se está procesando, espera el resultado
hasta `LLM_AGENT_MENTIONS_IN_FLIGHT_WAIT_MS` (2,5 s por defecto, debajo del corte de 3 s del
Gateway); si no llega a tiempo responde **`409` ProblemDetail** ("La mención se está procesando;
reintentá en unos segundos.").

| # | Propuesta | Estado |
|---|---|---|
| I-1 | `message_id` es único por mensaje del chat en toda la plataforma y no se reutiliza. | (a confirmar con Tema 11) |
| I-2 | Ante un `409`, `chat-service` reintenta más tarde con el mismo `message_id` en vez de publicar un error en el hilo. | (a confirmar con Tema 11) |

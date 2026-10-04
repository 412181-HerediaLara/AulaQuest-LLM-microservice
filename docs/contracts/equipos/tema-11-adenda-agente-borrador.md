# Adenda BORRADOR — Menciones al @agente desde el chat (Tema 07 ↔ Tema 11)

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

Hoy `llm-service` confía en el `sender_role` del cuerpo: cualquier servicio con un token válido
puede declarar `"student"` por un bot. Ya está construido el control, **apagado**
(`LLM_AGENT_ENFORCE_GATEWAY_IDENTITY=false`: solo deja un WARN con la discrepancia). Para
encenderlo hace falta acordar:

| # | Propuesta | Estado |
|---|---|---|
| A-1 | `chat-service` llama como principal de **servicio**: `X-Principal-Type: service`, `X-Service-Id: chat-service`. | (a confirmar con Tema 11) |
| A-2 | Scope nuevo **`llm.agent.mention`** en `X-Service-Scopes`, distinto de `moderation:decide`. | (a confirmar con Tema 11 y Tema 01) |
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

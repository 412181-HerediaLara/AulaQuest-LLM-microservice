# Plan de integración de moderación: chat/notificaciones (G02) y llm-service (G03)

> Estado al **2026-10-15**. Lo comparten los dos equipos para que cada uno sepa qué cambia el otro.
> Las reglas están en [`CONTRATO-MODERACION-LLM-CHAT.md`](CONTRATO-MODERACION-LLM-CHAT.md); este documento
> solo ordena el trabajo pendiente.

## 1. Dónde estamos

- **La integración nunca funcionó en producción.** `llm.moderation_decisions` solo tiene las pruebas
  manuales de G03; chat no llegó a hacer ningún pedido real.
- **Causa inmediata:** el pedido del token de servicio de chat falla con `415`, así que chat nunca nos llama
  (logs del server del 13/10, 18:21 y 18:36).
- **Causa de fondo:** el diccionario de chat decidía casi todo solo. Con el diccionario desplegado, solo
  **3 de los 160** casos del corpus llegan a `llm-service`. Con la `V39` de `develop` llegan **80 de 160**.
  Detalle en [`moderacion-corpus/README.md`](moderacion-corpus/README.md).
- **Plataforma: resuelta.** `tpi-system-compose` 1.33.18 registra el scope `llm.moderation.decide` y el
  cliente `notifications-service`. El Gateway ya enruta `/api/llm/**`. No hay que pedirle nada más.
- **El server corre todavía `tpi-notifications` `f42a96d` (13/10).** Lo que G02 arregló en `develop`
  (`ef96253`) no está desplegado.

## 2. Qué ya está hecho

| Lado | Hecho |
|---|---|
| G03 | Endpoint `POST /api/llm/moderation/v1/decisions` con scope `llm.moderation.decide` (OpenAPI 4.0.0), v10 desplegada, Kafka activo, eventos `RESOLVED` y `EXPIRED` en `snake_case` |
| G02 (`develop`, sin desplegar) | `PENDING` queda en espera; curso y emisor reales; retención de 25 h; aviso `HIGH` también desde `RESOLVED`; `decision_id` guardado y `REVERSED` al aceptar una apelación; listener viejo retirado; grupo propio por listener; consumidor de alertas `HIGH`; diccionario `V39` |

## 3. Qué cambia G03 (`llm-service`)

| # | Cambio | Estado |
|---|---|---|
| G03-1 | Contrato: decisiones **D-8** (el diccionario es un filtro de recall alto; `BLOCKED_LOCAL` es una lista corta acordada) y **D-9** (el corpus es la prueba de aceptación), y obligación 6 de §4.3 (retener `PENDING` más de 24 h) | Hecho en `feature/moderacion-diccionario-corpus-reversiones` |
| G03-2 | Script [`scripts/moderacion/medir_diccionario.py`](../../scripts/moderacion/medir_diccionario.py) que replica la Capa 1 de chat y mide un volcado del diccionario contra el corpus | Hecho, misma rama |
| G03-3 | Consumidor de `MODERATION_DECISION_REVERSED` en `chat.events`: valida, acepta solo `producer` `tema-11-chat`, deduplica por `event_id` y suma la métrica `llm.moderation.false_positive{provider,severity}`. Nunca cambia la decisión ni guarda texto | Hecho, misma rama |
| G03-4 | Skill Hub: actualizar `llm-service-chat-service-http-contract` (hoy v5, con datos viejos: `moderation:decide`, `chat-service`, 800 ms, `BAJA/MEDIA/ALTA`) y `llm-service-kafka-contract` (dice que el sobre es camelCase; el código publica `snake_case`). **Es lo que leen los agentes de G02** | Pendiente |
| G03-5 | Sumar al corpus casos de autolesión (hoy no hay ninguno) y recalibrar con el tráfico que de verdad va a llegar | Pendiente, después de G02-3 |
| G03-6 | Cerrar `tpi-system-compose#213`: el registro ya está resuelto | Pendiente |

## 4. Qué cambia G02 (chat/notificaciones)

| # | Cambio | Prioridad |
|---|---|---|
| G02-1 | **Token en JSON y en `snake_case`.** Users (`ClientCredentialsRequest`) espera `application/json` con `{client_id, client_secret, grant_type, scope, audience}`. Con `21f2df2` ya va en JSON pero en camelCase, y Users responde `400` ("client_id: must not be blank"). Falta `@JsonProperty("client_id")`, `@JsonProperty("client_secret")` y `@JsonProperty("grant_type")` en `ServiceTokenRequest`. Afecta también al cliente de directorio de Users, que usa el mismo provider | **Bloqueante** |
| G02-2 | **Desplegar `develop` en el server** después de G02-1 | **Bloqueante** |
| G02-3 | **Diccionario (`V40`):** pasar a `SUSPECT` `mierda`, `lpm`, `puta`/`puto`, `hdp`, `concha`/`conchudo` y variantes (hoy causan los 11 bloqueos indebidos); agregar `SUSPECT` de autolesión; cubrir amenazas veladas, coerción y odio sin insultos con regex sobre el texto normalizado, no con frases fijas. Medir con el script de G03-2 | Alta |
| G02-4 | **Headers `traceparent` y `X-Request-Id` en los eventos de `chat.events`.** `ModerationOutboxWorker` publica sin headers, y el contrato los exige (§5.1): sin ellos, `llm-service` manda cada `REVERSED` a `event_dead_letter` | Alta |
| G02-5 | Propagar `traceparent` y `X-Request-Id` también en la llamada HTTP a `llm-service` | Media |
| G02-6 | Deduplicar por `event_id` los eventos de `llm.events` | Media |
| G02-7 | Ante un `401` de `llm-service`: renovar el token y reintentar **una** vez en el mismo pedido | Media |
| G02-8 | Cablear `TimeboxedModeration` como bean del `ModerationPort`, o quitarlo si no se usa | Baja |

**Datos que no cambian** (corrigen el documento `soluciones-integracion-moderacion`):

- El cliente es `notifications-service` y el scope `llm.moderation.decide`. Ya están provistos; no hay que
  crear `chat-service` ni usar `moderation:decide`.
- Tiempos: `llm-service` decide en modo prioridad (proveedor principal y, si falla, el de respaldo), 1,8 s por
  proveedor, corte total de 2,1 s. Chat espera **2,5 s**: no bajarlo a 1,5 s, porque chat cortaría antes de
  que respondamos y todo saldría `PENDING`.
- `llm-service` autoriza por scope, no por el `X-Service-Id`: no se agrega un control por nombre de servicio.
- El sobre de Kafka es `snake_case` (`event_id`, `event_type`, `event_version`) en los dos lados.

## 5. Orden

1. **G02-1 y G02-2** destraban todo: sin ellos no hay ningún pedido real.
2. Con eso desplegado, **prueba conjunta (INT-05)** de los casos 2, 3, 4, 5 y 7 del contrato §6.3 y la caída,
   por el Gateway.
3. **G02-3** con el script de G03-2 en verde (0 escapes y 0 bloqueos indebidos en el corpus compartido);
   G03 corre además la parte reservada.
4. **G02-4** antes de probar reversiones de punta a punta.
5. **G03-5** recalibra con el diccionario nuevo ya desplegado.

## 6. Cómo se verifica

- En el server: los logs de `notifications-service` no muestran `415` ni `401` de `LlmModerationClientImpl`,
  y aparecen filas nuevas en `llm.moderation_decisions`.
- Los logs de `llm-service` muestran `POST /api/llm/moderation/v1/decisions -> 200` con `X-Service-Id`
  `notifications-service`.
- Caso 7 (proveedores caídos): chat muestra "en revisión", llega `RESOLVED` y el mensaje se publica o se
  bloquea.
- Reversión: un docente acepta una apelación de un bloqueo nuestro y sube
  `llm.moderation.false_positive` en `/actuator/prometheus`, sin filas nuevas en `event_dead_letter`.

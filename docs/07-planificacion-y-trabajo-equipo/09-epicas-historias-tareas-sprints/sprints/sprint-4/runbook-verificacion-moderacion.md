# Runbook de Verificación — Moderación de Chat (LLM-S11-H01)

> **Historia:** [LLM-S11-H01](../../historias/ep-08/h01.md) · **Épica:** EP-08 · Moderación integrada
> **Servicios involucrados:** `chat-service` (consumidor) ↔ `llm-service` (proveedor)
> **Endpoint:** `POST /api/llm/moderation/v1/decisions` (desde EP-08 / H01-06 la moderación responde solo bajo el prefijo del Gateway `/api/llm`)

Este documento provee la guía de verificación interactiva y los comandos `curl` para que el equipo de `chat-service` pueda probar y validar la integración del canal de moderación síncrona.

---

## 1. Requisitos Previos

- `llm-service` levantado en el puerto local (por defecto `8086` o `8080` según perfil) o accesible a través del API Gateway (`http://localhost:8080`).
- Identidad de servicio con scope `moderation:decide`. `llm-service` **no valida JWT**: confía en los headers que inyecta el API Gateway (DEC-08). Contra el servicio directo (overlay `compose.debug.yaml`, puerto 8086) se envían esos headers a mano; un Bearer sin firma da `401`.

Cabeceras de servicio para las pruebas (reemplazan al JWT de las versiones anteriores de este runbook):
```bash
SVC=(-H 'X-Principal-Type: service' -H 'X-Service-Id: chat-service' -H 'X-Service-Scopes: moderation:decide')
```

> **Contrato 1.2.0 (EP-08, borrador hasta firmar con G02):** chat ya no manda el texto de todos los
> mensajes, solo los **candidatos** que marcó su diccionario, con su **contexto** (`-2`, `-1` y `+1`
> opcional). El body es `idempotency_key` + `candidate` + `context`; la respuesta trae `decision`,
> `severity`, `decision_id`, `classifier_used` y `latency_ms`. Contrato:
> `docs/contracts/llm-service-v1-moderacion.openapi.yaml`.

**Qué veredicto esperar.** El veredicto lo da un clasificador real (omni-moderation), así que depende
de tener `LLM_MODERATION_OMNI_API_KEY` (o `LLM_MODERATION_CONTEXTUAL_API_KEY`) en el entorno:
- **Con key:** `ALLOW`/`BLOCK` con severidad `BAJA`/`MEDIA`/`ALTA`. Si omni tarda más de 800 ms,
  `PENDING`.
- **Sin key:** no hay proveedor, así que todo candidato queda `PENDING` (nunca `ALLOW`) y se guarda en
  la cola de re-moderación para resolverlo después.

---

## 2. Comandos de Verificación (cURL)

### Caso 1: Decisión de un candidato con contexto — 200 OK
```bash
curl -X POST "http://localhost:8086/api/llm/moderation/v1/decisions" "${SVC[@]}" \
  -H "Content-Type: application/json" \
  -d '{
    "idempotency_key": "msg-demo-001",
    "candidate": "che boludo, ¿tenés el apunte?",
    "context": [
      { "position": -2, "sender_id": "alumno-2", "text": "¿alguien fue a la clase de ayer?" },
      { "position": -1, "sender_id": "alumno-1", "text": "yo no pude ir" }
    ]
  }'
```
**Respuesta (200 OK), con key de omni:**
```json
{
  "decision": "ALLOW",
  "severity": "BAJA",
  "decision_id": "<uuid>",
  "classifier_used": "omni-moderation",
  "latency_ms": "<ms que tardó la clasificación>"
}
```
Sin key, o si omni no contesta a tiempo: `"decision": "PENDING"`, `"severity": null` y
`"classifier_used": null`. El texto del candidato **no** se guarda con la decisión (minimización); un
`PENDING` lo guarda solo mientras espera en la cola.

---

### Caso 2: Idempotencia (misma `idempotency_key`) — 200 OK
Reenviar el mismo pedido con `"idempotency_key": "msg-demo-001"`:
```bash
curl -X POST "http://localhost:8086/api/llm/moderation/v1/decisions" "${SVC[@]}" \
  -H "Content-Type: application/json" \
  -d '{ "idempotency_key": "msg-demo-001", "candidate": "che boludo, ¿tenés el apunte?" }'
```
**Respuesta esperada (200 OK):** la misma decisión (mismo `decision_id`), sin volver a llamar al
proveedor ni duplicar filas.

---

### Caso 3: Sin identidad de servicio o sin scope — 401 Unauthorized
Pedido sin las cabeceras `X-*` del gateway:
```bash
curl -i -X POST "http://localhost:8086/api/llm/moderation/v1/decisions" \
  -H "Content-Type: application/json" \
  -d '{ "idempotency_key": "msg-demo-002", "candidate": "hola" }'
```
**Respuesta esperada:** `401` con un `ProblemDetail` (RFC 7807).

---

### Caso 4: Payload inválido — 400 Bad Request
Pedido con `candidate` vacío (también da `400`: falta `idempotency_key`, `candidate` de más de 4096
caracteres o más de 3 mensajes de contexto):
```bash
curl -i -X POST "http://localhost:8086/api/llm/moderation/v1/decisions" "${SVC[@]}" \
  -H "Content-Type: application/json" \
  -d '{ "idempotency_key": "msg-demo-003", "candidate": "" }'
```
**Respuesta esperada:** `400` con un `ProblemDetail` (RFC 7807).

---

## 3. Script Automatizado de Verificación (`verificar-moderacion.sh`)

Comprueba el contrato, no el veredicto: acepta `ALLOW`, `BLOCK` o `PENDING`, porque sin key todo es
`PENDING`.

```bash
#!/usr/bin/env bash
set -e

BASE_URL="${1:-http://localhost:8086}"
URL="${BASE_URL}/api/llm/moderation/v1/decisions"
SVC=(-H 'X-Principal-Type: service' -H 'X-Service-Id: chat-service' -H 'X-Service-Scopes: moderation:decide')
JSON=(-H 'Content-Type: application/json')
BODY='{"idempotency_key":"test-sh-1","candidate":"hola"}'

echo "=== 1. Probando 200 OK con veredicto 1.2.0 ==="
FIRST=$(curl -s -f -X POST "$URL" "${SVC[@]}" "${JSON[@]}" -d "$BODY")
echo "$FIRST" | grep -E '"decision":"(ALLOW|BLOCK|PENDING)"'
echo " [OK]"

echo "=== 2. Probando idempotencia (mismo decision_id) ==="
SECOND=$(curl -s -f -X POST "$URL" "${SVC[@]}" "${JSON[@]}" -d "$BODY")
[ "$(echo "$FIRST" | grep -o '"decision_id":"[^"]*"')" = "$(echo "$SECOND" | grep -o '"decision_id":"[^"]*"')" ]
echo " [OK]"

echo "=== 3. Probando 401 sin identidad de servicio ==="
STATUS=$(curl -s -o /dev/null -w "%{http_code}" -X POST "$URL" "${JSON[@]}" -d "$BODY")
[ "$STATUS" -eq 401 ]
echo " [OK: Status 401]"

echo "=== 4. Probando 400 con candidato vacío ==="
STATUS=$(curl -s -o /dev/null -w "%{http_code}" -X POST "$URL" "${SVC[@]}" "${JSON[@]}" \
  -d '{"idempotency_key":"test-sh-2","candidate":""}')
[ "$STATUS" -eq 400 ]
echo " [OK: Status 400]"

echo "=== Todas las verificaciones pasaron con éxito ==="
```

---

## 4. Flujo completo verificado en vivo (2026-09-18): bloqueo → apelación → docente

> **Registro histórico (contrato 1.1.0).** Desde EP-08 / TEC-01 la apelación, los incidentes y la
> resolución docente pasaron a chat y están apagados por defecto: los pasos 2 a 4 responden `404` salvo
> que el servicio arranque con `MODERATION_HUMAN_LOOP_ENABLED=true` (plan B). El paso 1 usa el body
> 1.1.0 (`message_id`/`text`) y el motor determinista, que con el contrato 1.2.0 ya no atiende
> `/decisions`: para probar la decisión usá los casos de la sección 2.

```bash
B=http://localhost:8086/api/llm/moderation/v1
SVC=(-H 'X-Principal-Type: service' -H 'X-Service-Id: chat-service' -H 'X-Service-Scopes: moderation:decide' -H 'Content-Type: application/json')
ALU=(-H 'X-Principal-Type: user' -H 'X-User-Id: alumno-1' -H 'X-User-Roles: STUDENT' -H 'Content-Type: application/json')
DOC=(-H 'X-Principal-Type: user' -H 'X-User-Id: doc-1' -H 'X-User-Roles: TEACHER' -H 'X-Teacher-Course-Ids: c1' -H 'Content-Type: application/json')

# 1) chat pide decisión -> BLOCK + incident_id (guardalo en ID)
curl -s -X POST $B/decisions "${SVC[@]}" -d '{"message_id":"e2e-1","course_id":"c1","sender_id":"alumno-1","sender_role":"student","text":"mira http://a.com http://b.com http://c.com ya"}'
# 2) el alumno apela  -> 201 PENDING_REVIEW (otro usuario: 403; segunda vez: 409)
curl -s -X POST $B/appeals "${ALU[@]}" -d "{\"incident_id\":\"$ID\",\"appeal_reason\":\"Era un mensaje legitimo con enlaces de la catedra.\"}"
# 3) el docente lista su curso (curso ajeno: 403)
curl -s "$B/incidents?course_id=c1" "${DOC[@]}"
# 4) el docente resuelve (motivo < 20 caracteres: 400)
curl -s -X POST $B/incidents/$ID/resolve "${DOC[@]}" -d '{"resolution":"REVERSED","resolution_reason":"Los enlaces eran material de la catedra, falso positivo."}'
```

Mensajes disparadores (motor determinista, sin OpenAI): spam = ≥ 3 URLs; ofuscación = Base64 de código; ofensivo = insultos del diccionario; modo degradado = texto con palabras como `amenaza`/`dudoso` (dispara el clasificador contextual; sin API key responde `PENDING_REVIEW` con `degradation_reason: CONTEXTUAL_UNAVAILABLE`, nunca `ALLOW`).

## 5. Re-moderación de los `PENDING` (EP-08, H06): reintentos, cierre fail-closed y alertas

Cuando el clasificador no responde, la API devuelve `PENDING` y el candidato queda en la cola
`llm.moderation_remoderation_queue`. `ModerationRemoderationWorker` la procesa en segundo plano y publica el
veredicto diferido `MODERATION_DECISION_RESOLVED` en `llm.events` (Key = `messageId`).

### Qué pasa si el proveedor sigue caído (cierre fail-closed)

Un mensaje retenido no puede quedar `PENDING` para siempre. Si la re-moderación agota los intentos
(`max-attempts`) o el trabajo supera el TTL (`ttl`, 24 h), **el mensaje se cierra con un `BLOCK` por defecto**:

- `decision = BLOCK`, `severity = MEDIA`, y se emite `MODERATION_DECISION_RESOLVED` con ese veredicto.
- Se distingue de un bloqueo por contenido por `reason_code = ENGINE_UNAVAILABLE`, `classifier_used = none` y
  `degradation_reason = CONTEXTUAL_UNAVAILABLE` en la fila final (append-only, apunta al `PENDING` con `supersedes_id`).
- **Impacto:** un corte largo del proveedor puede bloquear mensajes legítimos. Es la opción segura (sin veredicto de
  un proveedor no se publica). Cómo se revierte un bloqueo así desde chat/docente **no está verificado**: confirmarlo con chat-service.
- El trabajo queda `FAILED`, sin texto del alumno (E-7), y suma a `llm.moderation.queue.failed`.
- Sin proveedores configurados el worker no reclama la cola (loguea una vez); esos trabajos se cierran por TTL.
  Ojo en dev/staging sin claves: **todo candidato `PENDING` termina `BLOCK` a las 24 h** y emite el evento.
- El vencimiento por TTL corre en lotes (`expiry-batch-size`) y **una transacción por trabajo**: uno que falla
  (por ejemplo el outbox) queda `PENDING` y se reintenta en la pasada siguiente sin frenar a los demás. No toca los
  trabajos con lease vigente (alguien los está procesando).
- Si el mensaje ya tenía veredicto (docente u otro worker), el trabajo se cierra `DONE`: no inserta nada y no suma a
  `llm.moderation.queue.failed`. Esa métrica cuenta solo mensajes que realmente quedaron en `BLOCK` por defecto.
- Un veredicto real que llega justo en el borde del TTL puede perder contra el `BLOCK` por defecto ya insertado.

### Propiedades (`llm.moderation.queue.*`)

| Propiedad | Defecto | Efecto |
|---|---|---|
| `batch-size` | 10 | Trabajos reclamados por pasada |
| `max-attempts` | 288 | Intentos antes del cierre fail-closed (≈ 24 h con backoff acotado, igual que el TTL) |
| `retry-delay-ms` | 5000 | Primera espera; se duplica en cada intento |
| `max-retry-delay-ms` | 300000 | Tope de la espera (5, 10, 20, 40, 80, 160 s y luego 300 s) |
| `poll-delay-ms` | 2000 | Pausa entre pasadas (también la primera) |
| `ttl` | PT24H | Antigüedad máxima de un trabajo `PENDING` |
| `expiry-delay-ms` | 3600000 | Pausa entre pasadas del vencimiento por TTL |
| `expiry-batch-size` | 100 | Trabajos vencidos por consulta (la pasada sigue hasta vaciar el atraso) |

El intento se cuenta al **reclamar** el trabajo (no al reprogramarlo): un trabajo que mata el proceso también suma.
Limitación conocida: `max-attempts` cubre por igual un proveedor caído y un error del propio código; un trabajo roto
por un bug se reintenta hasta el tope (el log pasa a `WARN` desde el segundo intento). Separar ambos casos requiere una
columna nueva en la cola (por ejemplo `error_attempts`), pendiente de aprobación de cambio de base.
Los ITs fijan `poll-delay-ms` en 1 h (`AbstractIntegrationIT`) para que el worker de fondo no le robe la cola a los
tests que la manejan a mano.

### Métricas y alertas

Las alertas son **sugerencias a validar con quien opera el servicio** (los umbrales no salen de un estándar del repo).

| Métrica | Alerta sugerida |
|---|---|
| `llm.moderation.queue.pending` (gauge) | Que no baje de 0 mientras el proveedor está sano: el worker no avanza |
| `llm.moderation.queue.failed` (counter) | Cualquier incremento: hubo mensajes cerrados con BLOCK por defecto; revisar el proveedor |

### Limitación conocida (trazabilidad)

El evento diferido lo publica un worker sin contexto de request, así que sus headers Kafka `traceparent` y
`X-Request-Id` son nuevos y **no** los de la request original (`KAFKA_EVENT_STANDARD.md §9`). Reutilizar los originales
exige guardarlos en la cola (columnas nuevas): queda pendiente de aprobación de cambio de base.

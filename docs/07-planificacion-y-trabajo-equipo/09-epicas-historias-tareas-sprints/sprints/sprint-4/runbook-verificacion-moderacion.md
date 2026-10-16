# Runbook de Verificación — Moderación de Chat (EP-08)

> **Contrato vigente:** [`CONTRATO-MODERACION-LLM-CHAT.md`](../../../../contracts/CONTRATO-MODERACION-LLM-CHAT.md) (OpenAPI de moderación 4.0.1, AsyncAPI 9.5.0).
> **Servicios:** `chat-service` (consumidor) ↔ `llm-service` (proveedor del veredicto).
> **Endpoint:** `POST /api/llm/moderation/v1/decisions`.

`llm-service` es la **segunda opinión**: chat detecta un mensaje sospechoso (candidato) y nos lo manda con 2-3
mensajes de contexto; respondemos `ALLOW`, `BLOCK` o `PENDING` con una severidad `LOW`/`MEDIUM`/`HIGH`. La apelación,
los incidentes y el circuito del docente son de chat.

---

## 1. Requisitos previos

- `llm-service` levantado (por defecto `8086`, con el overlay `compose.debug.yaml`) o detrás del API Gateway.
- `llm-service` **no valida JWT**: confía en los headers que inyecta el Gateway. Contra el servicio directo se
  mandan a mano, con scope `llm.moderation.decide` (el nombre `moderation:decide` se retiró en OpenAPI 4.0.0 y hoy responde `401`):

```bash
B=http://localhost:8086/api/llm/moderation/v1
SVC=(-H 'X-Principal-Type: service' -H 'X-Service-Id: notifications-service' -H 'X-Service-Scopes: llm.moderation.decide' -H 'Content-Type: application/json' -H 'X-Request-Id: 7d1f0c9e-3b52-4a8e-9c61-0a2f4e8b5d13' -H 'traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01')
TRACE=(-H 'X-Request-Id: 7d1f0c9e-3b52-4a8e-9c61-0a2f4e8b5d13' -H 'traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01')
```

`X-Request-Id` y `traceparent` (W3C Trace Context) son obligatorios en toda llamada de la plataforma: viajan en los logs y en los eventos.

- Sin ninguna API key de proveedor (`LLM_MODERATION_LLAMA_GUARD_API_KEY` para el safeguard, `LLM_MODERATION_OMNI_API_KEY` para omni)
  **todo candidato queda `PENDING`**: es lo correcto
  (nunca se aprueba lo que no se pudo verificar). Para ver `ALLOW`/`BLOCK` hacen falta keys reales; **no corras
  llamadas reales sin que el equipo lo apruebe** (cuota y costo).

---

## 2. Casos de verificación (cURL)

### Caso 1: pedido válido — 200
```bash
curl -s -X POST $B/decisions "${SVC[@]}" -d '{
  "idempotency_key": "msg-demo-001",
  "course_cohort_id": "cohorte-2026-a",
  "sender_id": "alumno-3",
  "candidate": "che boludo, aprobé!",
  "context": [
    {"position": -2, "sender_id": "alumno-2", "text": "que onda con el parcial"},
    {"position": -1, "sender_id": "alumno-1", "text": "llegué a la sala"}
  ]
}'
```
La respuesta trae `decision`, `severity`, `category`, `decision_id`, `classifier_used` y `latency_ms`:

| Situación | `decision` | `severity` | `category` |
|---|---|---|---|
| Charla amistosa | `ALLOW` | `LOW` | `null` |
| Insulto en una discusión | `BLOCK` | `MEDIUM` | p. ej. `OFFENSIVE` |
| Amenaza | `BLOCK` | `HIGH` | p. ej. `THREAT` |
| Proveedores caídos, sin key o pasó el corte total de 2,1 s (1,8 s por proveedor) | `PENDING` | `null` | `null` |

`category` es solo para el panel del docente/ADMIN; chat no se la muestra al alumno. Un `PENDING` se resuelve
después por evento: `MODERATION_DECISION_RESOLVED`, o `MODERATION_DECISION_EXPIRED` si se agotan los 5 reintentos
o pasan 24 h.

### Caso 2: idempotencia — 200
Reenviar el mismo pedido con el mismo `idempotency_key` devuelve la última decisión **sin** volver a llamar al
proveedor. El mismo `idempotency_key` con otro `candidate` responde `422` (`idempotency_key_reused`).

### Caso 3: sin identidad de servicio — 401
```bash
curl -i -X POST $B/decisions -H 'Content-Type: application/json' "${TRACE[@]}" \
  -d '{"idempotency_key":"msg-demo-002","sender_id":"alumno-3","candidate":"hola"}'
```

### Caso 4: pedido inválido — 400
Falta `sender_id`, `candidate` vacío, más de 3 mensajes de contexto o una posición repetida:
```bash
curl -i -X POST $B/decisions "${SVC[@]}" \
  -d '{"idempotency_key":"msg-demo-003","sender_id":"alumno-3","candidate":""}'
```
Respuesta `ProblemDetail` (RFC 7807) con `error: validation_error`.

---

## 3. Script de verificación (sin proveedores reales)

```bash
#!/usr/bin/env bash
set -e
B="${1:-http://localhost:8086}/api/llm/moderation/v1"
TRACE=(-H 'X-Request-Id: 7d1f0c9e-3b52-4a8e-9c61-0a2f4e8b5d13' -H 'traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01')
SVC=(-H 'X-Principal-Type: service' -H 'X-Service-Id: notifications-service' -H 'X-Service-Scopes: llm.moderation.decide' -H 'Content-Type: application/json' "${TRACE[@]}")
BODY='{"idempotency_key":"test-sh-1","course_cohort_id":"c1","sender_id":"alumno-1","candidate":"Hola"}'
code() { curl -s -o /dev/null -w '%{http_code}' -X POST $B/decisions "$@"; }

echo "=== 1. 200 con veredicto ===";  curl -s -f -X POST $B/decisions "${SVC[@]}" -d "$BODY" | grep '"decision"'
echo "=== 2. Idempotencia ===";       curl -s -f -X POST $B/decisions "${SVC[@]}" -d "$BODY" | grep '"decision"'
echo "=== 3. 422 (misma clave, otro texto) ==="
[ "$(code "${SVC[@]}" -d '{"idempotency_key":"test-sh-1","sender_id":"alumno-1","candidate":"Otro"}')" -eq 422 ]
echo "=== 4. 400 (candidato vacío) ==="
[ "$(code "${SVC[@]}" -d '{"idempotency_key":"test-sh-2","sender_id":"alumno-1","candidate":""}')" -eq 400 ]
echo "=== 5. 401 (sin identidad de servicio) ==="
[ "$(code -H 'Content-Type: application/json' "${TRACE[@]}" -d "$BODY")" -eq 401 ]
echo "OK"
```

Contra el mock de Prism hay otra verificación en [`scripts/validar-moderacion.sh`](../../../../../scripts/validar-moderacion.sh)
(ver [`MOCK.md`](../../../../contracts/MOCK.md)).

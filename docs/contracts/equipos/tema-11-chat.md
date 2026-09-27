# Contrato de integración — `llm-service` (Tema 07) ↔ Chat/Notificaciones (Tema 11)

> Contrato consolidado con Tema 11. Los schemas ejecutables del repositorio —
> [OpenAPI de moderación](../llm-service-v1-moderacion.openapi.yaml) y
> [AsyncAPI](../llm-service.asyncapi.yaml) — prevalecen ante cualquier diferencia de detalle.
> Tema 11 (`chat-service`) confirma los puntos marcados 🔴.

## 0. Quién es dueño de qué

**"El chat es de Tema 11. Nosotros aportamos una función, no una funcionalidad."**

- **Tema 11** es dueño del chat completo: canales, hilos, citas, entrega de mensajes, la pantalla
  del dashboard de incidentes, el envío de notificaciones a alumnos, y la purga al archivar el
  curso.
- **Tema 07** es dueño de la capa de moderación: la decisión (capa determinística + clasificador
  contextual), el registro de incidentes, las apelaciones y la política de retención de evidencia.

Antes de publicar cualquier mensaje, Tema 11 llama de forma **síncrona** a `llm-service` y publica
**solo si la decisión es `ALLOW`**. Tema 07 nunca decide qué se muestra en el chat; solo dice si un
mensaje puede pasar.

## 1. Reglas generales

| Elemento | Regla |
|---|---|
| Transporte HTTP | Todo bajo `/api/llm/moderation/v1/**`, por el API Gateway (`/moderation/v1/**` directo solo contra el mock/debug). |
| Autenticación en `/decisions` | Principal de **servicio**: `X-Principal-Type: service`, `X-Service-Id: chat-service`, `X-Service-Scopes: moderation:decide`. El servicio no valida JWT: confía en los headers `X-*` que inyecta el Gateway (DEC-08). |
| Autenticación en apelaciones | Principal de **usuario**: `X-User-Id` (solo el dueño del incidente puede apelar). |
| Autenticación en incidentes/retención | Principal de usuario con `X-User-Roles` (`TEACHER` para incidentes de su curso, `ADMIN` para retención) y `X-Teacher-Course-Ids` para filtrar cursos asignados. |
| Idempotencia | `POST /decisions` es idempotente por `message_id`: reenviarlo devuelve la decisión original aunque cambie el texto (la discrepancia se loguea, no se re-evalúa). |
| Errores | RFC 7807 (`application/problem+json`). `400` datos inválidos, `401` sin headers de principal, `403` curso ajeno o rol insuficiente, `404` recurso inexistente, `409` conflicto (apelación duplicada, retiro de decisión sin revisión), `422` estado no apelable. |
| Mensajería asíncrona | Envelope de plataforma `{eventId, eventType, eventVersion, timestamp, producer, payload}` con `eventVersion: 1` obligatorio, JSON plano, `eventType` en `MAYÚSCULAS_CON_GUION_BAJO` (skill `contratos-kafka` de Notificaciones). Un dominio = un tópico: lo de Tema 07 va por `llm.events`. |

## 2. Qué nos llama Tema 11 (moderar antes de publicar)

### 2.1 `POST /moderation/v1/decisions` — Decisión síncrona, siempre antes de publicar

Vigente desde 2026-09-19. **Timeout interno 800 ms**: si vence, responde `PENDING` y Tema 11 NO
debe publicar — nunca se aprueba automáticamente un mensaje que no pudo verificarse.

**Request** (`ModerationDecisionRequest`):

```json
{
  "message_id": "msg-001",
  "course_id": "curso-42",
  "sender_id": "alumno-1",
  "sender_role": "student",
  "text": "Hola profe, cuando es la entrega?"
}
```

| Campo | Obligatorio | Descripción |
|---|---|---|
| `message_id` | Sí | Clave de idempotencia. |
| `course_id` | Sí | — |
| `sender_id` | **Sí, desde v1.1.0** | Dueño del incidente; solo él puede apelar (anti-IDOR). |
| `sender_role` | Sí | `student` \| `teacher` \| `system`. |
| `text` | Sí | 1–4096 caracteres, solo el mensaje, nunca el historial del chat. |
| `context_flags` | No | Contexto inmediato (p. ej. `thread_id`, `is_reply`, si el emisor tiene un desafío activo). Nunca historial. |

**Response `200`** (`ModerationDecisionResponse`) — cuatro ejemplos reales capturados del servicio:

```json
{ "message_id": "msg-001", "decision": "ALLOW", "reason_code": "CLEAN", "classifier_used": "deterministic", "latency_ms": 3, "incident_id": null }
```
```json
{ "message_id": "msg-002", "decision": "BLOCK", "reason_code": "SPAM", "classifier_used": "deterministic", "latency_ms": 1, "incident_id": "eee5cf4d-2903-42dd-bcc8-fead34b06450" }
```
```json
{ "message_id": "msg-009", "decision": "PENDING_REVIEW", "reason_code": "NEEDS_REVIEW", "classifier_used": "fallback", "latency_ms": 599, "incident_id": "d2097bef-cd56-425a-a3ff-415b00bbfff9", "degradation_reason": "CONTEXTUAL_UNAVAILABLE" }
```
```json
{ "message_id": "msg-010", "decision": "PENDING", "reason_code": "ENGINE_UNAVAILABLE", "classifier_used": "fallback", "latency_ms": 801, "incident_id": "7d6f0a9e-1b2c-4d3e-8f40-5a6b7c8d9e01", "degradation_reason": "FULL_ENGINE_UNAVAILABLE" }
```

| `decision` | Qué debe hacer Tema 11 |
|---|---|
| `ALLOW` | Publicar el mensaje. |
| `BLOCK` | No publicar. Mostrar al alumno que fue bloqueado; puede apelar con `incident_id`. |
| `PENDING` | No publicar (timeout de 800 ms o motor completo caído). Nunca se asume `ALLOW`. |
| `PENDING_REVIEW` | No publicar. Modo degradado (clasificador contextual caído): queda en bandeja del docente. |

### Arquitectura de la decisión (para entender los tiempos de respuesta)

Dos capas: una determinística en memoria (listas, spam por frecuencia, forma de código, integridad
académica) y, solo para el residuo que esa capa no resuelve, un clasificador contextual
(`omni-moderation-latest`) protegido por Circuit Breaker.

```mermaid
sequenceDiagram
    autonumber
    participant T11 as Tema 11 · Chat
    participant API as llm-service · /moderation/v1/decisions
    participant CL as Capa determinística
    participant CB as Circuit Breaker
    participant CLF as Clasificador contextual

    T11->>API: POST /moderation/v1/decisions · sync
    API->>CL: normalizar + correr todos los detectores
    alt la capa determinística ya decide
        CL-->>API: decision · classifier_used = deterministic
    else necesita el residuo contextual
        CL->>CB: consultar
        alt breaker cerrado
            CB->>CLF: texto sin léxico explícito de acoso/amenaza
            CLF-->>CB: veredicto
            CB-->>API: decision · classifier_used = contextual
        else breaker abierto
            CB-->>API: decision = PENDING_REVIEW · classifier_used = fallback
        end
    end
    API-->>T11: message_id, decision, reason_code, classifier_used, latency_ms, incident_id
    Note over T11: NO entrega el mensaje hasta decision = ALLOW
```

**Fail-open con red, no fail-open sin moderación:** ante cualquier falla del clasificador
contextual, el sistema no bloquea el chat entero — degrada a revisión docente en vez de rechazar
todo. La capa determinística sigue decidiendo sola.

### 2.2 `DELETE /moderation/v1/decisions/{message_id}` — Retirar una decisión

Un `ALLOW` nunca abre incidente, así que retirarlo es un error de protocolo: `409`
(`PROTOCOL_VIOLATION`). Cualquier otra decisión solo puede retirarse si existe una resolución
docente registrada; si no, también `409`. `204` si está autorizado.

### 2.3 `POST /moderation/v1/appeals` — El alumno apela un `BLOCK` propio

Solo el `sender_id` dueño del incidente puede apelar. Request:

```json
{ "incident_id": "eee5cf4d-2903-42dd-bcc8-fead34b06450", "appeal_reason": "Era un mensaje legitimo con enlaces de la catedra." }
```

Response `201`:

```json
{
  "appeal_id": "46df5d9d-6272-4e6e-ac0f-ccc3bd67808f",
  "incident_id": "eee5cf4d-2903-42dd-bcc8-fead34b06450",
  "user_id": "alumno-1",
  "appeal_reason": "Era un mensaje legitimo con enlaces de la catedra.",
  "status": "PENDING_REVIEW",
  "created_at": "2026-09-18T20:51:03.404426145Z",
  "updated_at": "2026-09-18T20:51:03.404426145Z"
}
```

`409` si ya existe una apelación para ese incidente; `422` si el incidente no está en estado
`BLOCK` (ya resuelto o en revisión).

### 2.4 `GET /moderation/v1/appeals/{appealId}` — El alumno consulta su apelación

`200` con el mismo shape de `Appeal` de arriba. `403`/`404` si no es el dueño o no existe.

### 2.5 `GET /moderation/v1/incidents` — El docente lista incidentes de su curso

Paginado, máximo 50 por página. `status=PENDING_REVIEW` (default) incluye `BLOCK` y
`PENDING_REVIEW` sin resolver. Un curso ajeno da `403` y nunca filtra datos.

```json
{
  "content": [
    {
      "incident_id": "eee5cf4d-2903-42dd-bcc8-fead34b06450",
      "message_preview": "mira http://a.com http://b.com http://c.com ya",
      "reason_code": "SPAM",
      "decision": "BLOCK",
      "created_at": "2026-09-18T20:51:02.857527Z",
      "has_appeal": true,
      "appeal_reason": "Era un mensaje legitimo con enlaces de la catedra.",
      "course_id": "curso-42",
      "status": "BLOCK"
    }
  ],
  "page": 0, "size": 20, "total_elements": 1, "total_pages": 1
}
```

### 2.6 `GET /moderation/v1/incidents/{incidentId}` — Detalle de un incidente

Si el incidente fue purgado por retención, `content` viene nulo/omitido (nunca expone el historial
completo del chat, solo el texto del mensaje bloqueado).

### 2.7 `POST /moderation/v1/incidents/{incidentId}/resolve` — El docente confirma o revierte

Auditado, `resolved_by` nunca anónimo. Request:

```json
{ "resolution": "REVERSED", "resolution_reason": "Los enlaces eran material de la catedra, falso positivo." }
```

Response `200`:

```json
{
  "incident_id": "eee5cf4d-2903-42dd-bcc8-fead34b06450",
  "resolution": "REVERSED",
  "resolved_by": "doc-1",
  "resolution_reason": "Los enlaces eran material de la catedra, falso positivo.",
  "resolved_at": "2026-09-18T20:51:03.687825741Z",
  "status": "REVERSED"
}
```

### 2.8 `GET`/`PUT /operations/retention-policy/moderation` — Solo `ADMIN`

Lee o cambia los días de retención de evidencia por tipo de incidente, sin redespliegue. No es una
operación de Tema 11.

## 3. Qué le pedimos a Tema 11

Tema 07 no le pide datos a Tema 11 por fuera del propio request de `/decisions` — la integración es
unidireccional en el sentido síncrono (Tema 11 llama, Tema 07 responde). Lo que sí necesitamos que
Tema 11 **confirme sobre su propio comportamiento**, porque cambia cómo deben reaccionar del otro
lado, está en la sección 6.

## 4. Qué le damos a Tema 11 por Kafka

**`MESSAGE_UNBLOCKED`** en el tópico `llm.events` (asignado en `contratos-kafka`, todavía no creado en el
broker compartido), key `messageId` — se publica cuando el docente revierte un bloqueo
(`resolution: REVERSED`). `llm.events` mezcla varios `eventType` (scores, intentos cerrados): filtren por
`eventType` y usen un `group-id` propio (`tema-11-...-group`). El payload de ejemplo de `MESSAGE_UNBLOCKED` en
`contratos-kafka` §4.2 es ilustrativo; vale este:

```json
{
  "eventId": "a1b2c3d4-0000-4000-8000-000000000001",
  "eventType": "MESSAGE_UNBLOCKED",
  "eventVersion": 1,
  "timestamp": "2026-09-18T20:51:03Z",
  "producer": "tema-07-llm-service",
  "payload": {
    "messageId": "msg-002",
    "incidentId": "eee5cf4d-2903-42dd-bcc8-fead34b06450",
    "courseId": "curso-42",
    "userId": "alumno-1",
    "resolvedBy": "doc-1",
    "resolution": "REVERSED",
    "resolutionReason": "Los enlaces eran material de la catedra, falso positivo."
  }
}
```

Tema 07 también intenta un aviso complementario por HTTP: `POST` por el Gateway a
`/api/notifications/v1/moderation-events` (ruta **supuesta**, best effort, con
`NOTIFICATIONS_ENABLED=false` corre en modo mock/solo log) — ese aviso va hacia
`notification-service`, no hacia Tema 11 directamente, se menciona para panorama completo.

**Al revertir un bloqueo, Tema 11 es quien debe publicar/mostrar el mensaje en el chat** — Tema 07
solo avisa que ocurrió, no reinserta el mensaje.

## 5. Bloqueos críticos

Ninguno de infraestructura externa (a diferencia de Tema 02 con el Golden Set). El único bloqueo
real es de datos: mientras Tema 11 no mande `sender_id` real (ver 6.C1), los incidentes no tienen
dueño real y las apelaciones no se pueden validar contra su dueño legítimo.

## 6. Resumen de puntos abiertos (a confirmar con Tema 11)

| # | Punto | Por qué importa | Estado |
|---|---|---|---|
| C1 | ¿Cuándo empiezan a enviar `sender_id` real? | Hoy lo mockean; sin esto los incidentes no tienen dueño real. | 🔴 A confirmar |
| C2 | ¿Cómo manejan `PENDING`/`PENDING_REVIEW` en la UI del alumno (spinner, "en revisión", reintento)? | Definir si reintentan con el mismo `message_id` (recomendado: es idempotente). | 🔴 A confirmar |
| C3 | ¿Qué hace Tema 11 si el timeout de 800 ms vence del lado de ellos (sin respuesta nuestra)? | Debe tratarlo como `PENDING`, no publicar. | 🔴 A confirmar |
| C4 | ¿Quién reintenta y cuántas veces si `llm-service` responde `5xx`? | Evitar duplicados: siempre reusar `message_id`. | 🔴 A confirmar |
| C5 | ¿Escuchan `MESSAGE_UNBLOCKED` por Kafka o prefieren el callback HTTP? | Al revertir, Tema 11 debe publicar/mostrar el mensaje — hay que elegir un solo canal. | 🔴 A confirmar |
| C6 | ¿Necesitan retirar un mensaje ya publicado? | Un `ALLOW` no se retira sin revisión explícita; si hace falta, define un flujo nuevo. | 🔴 A confirmar |
| N1 | (Con `notifications-service`, no con Tema 11) ¿La ruta y el payload de moderation-events son los que esperan? | Afecta si el aviso HTTP llega o queda en mock. | 🔴 A confirmar (otro equipo) |

**Fuera de Tema 11 (para que no se mezcle):** los períodos de retención 30/90 días son decisión de
producto/seguridad, no de chat. Los umbrales de los detectores son calibración interna de Tema 07
con datos reales.

## 7. Cómo seguir

1. Tema 11 confirma o corrige C1 a C6 de la sección 6, uno por uno — empezando por C1 (`sender_id`
   real), que bloquea que las apelaciones tengan sentido.
2. Una vez acordado un punto, se actualiza el mismo día
   `docs/contracts/llm-service-v1-moderacion.openapi.yaml` y
   `docs/contracts/moderacion-pendientes-chat-service.md` en el repo de Tema 07, y este documento
   deja de listarlo como 🔴.
3. Contacto técnico: equipo de Tema 07 (EP-08) — registro vivo de pendientes en
   `docs/contracts/moderacion-pendientes-chat-service.md` del repo.

## 8. Alineación de auditoría Kafka (2026-09-26)

`MESSAGE_UNBLOCKED` está implementado y se publica en `llm.events` con key `messageId`; el tópico está
asignado en `contratos-kafka` pero todavía no existe en el broker compartido. Todo mensaje Kafka usa el
envelope de seis campos con `eventVersion: 1` y los headers obligatorios `eventId`, `eventType`,
`traceparent` W3C y `X-Request-Id`.
La auditoría identificó una brecha de propagación de correlación en el flujo Kafka→Kafka; debe
corregirse en código y pruebas, no relajarse en el contrato.

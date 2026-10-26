# Contrato de integración de moderación — `llm-service` (Tema 07) ↔ chat y notificaciones (Tema 11)

| | |
|---|---|
| **Versión del documento** | 1.0.0 |
| **Estado** | **Decisión interna de G03 (2026-10-07):** el equipo no espera más cambios y lo trata como estable, pero **G02 todavía no lo aceptó por escrito**. INT-01 sigue abierta hasta esa aceptación |
| **Fecha** | 2026-10-06 |
| **Lo redacta** | G03 `llm-service` (moderador, EP-08, épica #340) |
| **Lo firman** | G03 `llm-service` · G02/Tema 11 (chat + notificaciones) · PO (solo D-1) |
| **Forma máquina** | OpenAPI `llm-service-v1-moderacion.openapi.yaml` y AsyncAPI `llm-service.asyncapi.yaml` (se actualizan en H01-07, ver §10 y §11) |

> **En una línea.** El diccionario de chat marca los mensajes sospechosos (*candidatos*). Chat nos pregunta
> por HTTP, antes de publicar. Nosotros contestamos **pasa / no pasa / esperá**, más **qué tan grave es**.
> Si contestamos "esperá", el veredicto llega después por Kafka. Todo lo demás (avisos, apelación,
> resolución del docente, evidencia) es de chat.

---

## 1. Alcance y precedencia

**Este documento es la fuente única** de cómo trabajan `llm-service` y chat/notificaciones para moderar
mensajes. Reemplaza, en lo que se refiere a moderación, a:

| Documento anterior | Qué pasa con él |
|---|---|
| `CONTRATO_INTEGRACION_MODERACION_IA.md` v1.0.0 (notificaciones) | Reemplazado. Sus campos se reubican en el Anexo A |
| `BE_PROPUESTA_MODERACION_CHAT_v2.md` §2 (Capa 2), §3, §5 y el diagrama | Reemplazado en lo que toca a la IA. Las capas 0 y 1, la purga y el outbox de chat siguen siendo de chat |
| Adenda `EP-08-moderation-context-severity.md` (1.2.0) y agenda G02 | Absorbidas y cerradas por este documento |
| `moderacion-pendientes-chat-service.md` y la sección de moderación de `tema-11-chat.md` | Desactualizados (hablan de 1.1.0); se reescriben apuntando acá |
| `.skill-hub/chat-service-moderation-contract.md` | Espejo desactualizado; se republica |

**Precedencia.** Este documento manda sobre el *comportamiento y las reglas*. Los YAML mandan sobre la
*forma exacta* de los campos. Una diferencia entre ambos es un defecto: lo corrige quien la detecte y avisa
a la otra parte.

**Convención de nombres.** Es una **regla de proyecto**, definida por encima de los equipos: no se negocia en este
contrato y aplica por igual a `llm-service` y a chat/notificaciones. Cada equipo adapta lo suyo. (En
`llm-service` la adenda `snake-case-wire.md` ya la aplica a HTTP; este contrato la extiende a los eventos.)

| Dónde | Formato | Ejemplos |
|---|---|---|
| Cuerpo HTTP (pedido, respuesta y `problem+json`) | `snake_case` | `idempotency_key`, `decision_id`, `request_id` |
| Payload de eventos Kafka | `snake_case` | `message_id`, `decision_id`, `resolved_at` |
| Sobre de eventos Kafka (6 campos) | `snake_case` (contratos-kafka v8, AsyncAPI 9.0.0) | `event_id`, `event_version` |
| Valores de enum | `MAYÚSCULAS` | `ALLOW`, `LOW`, `SELF_HARM` |
| Headers y path params | no cambian | `X-Request-Id`, `traceparent`, `{message_id}` |

La regla: **todo lo que cruza entre equipos viaja en `snake_case`**, tanto el cuerpo HTTP como el payload de
los eventos. Las únicas excepciones son lo que fija la plataforma: los headers y los valores de enum.
El sobre de 6 campos que publicamos también va en `snake_case` desde el AsyncAPI 9.0.0. Dentro de cada servicio el código puede usar el estilo que
prefiera; lo que cuenta es el nombre en el cable.

Consecuencia: desde el AsyncAPI 9.0.0 el outbox serializa **todos** los payloads con `snake_case`, así que el
tópico `llm.events` ya no mezcla estilos (moderación, puntajes, evaluador, ingesta RAG). Los eventos que llm-service
consume (`EnvelopeEntrante`) también se leen en `snake_case`, sin aliases. Cada consumidor filtra por `event_type`.

---

## 2. Quién hace qué

| `llm-service` (G03) | Chat / notificaciones (Tema 11) |
|---|---|
| Verificar el candidato y asignar **severidad** y **categoría** | **Diccionario**, normalización, caché y **lista de disparadores** |
| Elegir proveedor de moderación (prioridad con respaldo) | Decidir qué mensajes son candidatos |
| Registrar la decisión **sin texto** (auditoría e idempotencia) | Publicar, retener o bloquear según el veredicto |
| Cola de re-moderación y **veredicto diferido** | Retener el candidato `PENDING` hasta que llegue el veredicto |
| Calibrar umbrales | Avisar al emisor (mensaje genérico) y al docente y ADMIN ante `HIGH` |
| — | **Circuito humano:** incidente, apelación, resolución docente, restitución, evidencia y su purga |
| — | Mandarnos las reversiones del docente (solo como métrica, ver §5.3) |

**Recorrido de un mensaje (lado chat, sin cambios):**

```
mensaje ──► Capa 0 caché (hash) ──hit──► publica
              │ miss
              ▼
           Capa 1 diccionario (normaliza + Aho-Corasick)
              ├─ ALLOWED ───────────► publica (NO llama a llm-service)
              ├─ BLOCKED_LOCAL ─────► bloquea e incidente de chat (NO llama a llm-service)
              └─ SUSPECT (candidato) ──► POST /decisions a llm-service  ◄── este contrato
```

Reglas de este recorrido:

1. **Solo los `SUSPECT` llegan a `llm-service`** (decisión D-1). El texto de `BE_PROPUESTA v2` que dice
   que a la IA llegan los mensajes "nuevos y limpios" queda **sin efecto**.
2. **La lista de disparadores no es solo de insultos (D-2).** Tiene que incluir también frases de amenaza y
   acoso sin groserías ("sé dónde vivís", "cuidate a la salida", "te voy a…"). Un mensaje que no coincide con
   nada **nunca llega a nosotros**, y por lo tanto una amenaza fuera de la lista nunca se revisa.
3. **Spam, filtración de soluciones y Base64 los cubre el diccionario de chat.** Nuestros proveedores no
   los detectan.
4. Si chat guarda en su caché (Capa 0) los mensajes que nosotros aprobamos, el riesgo es suyo: un `ALLOW`
   depende del contexto, y el mismo texto con otro contexto puede dar otro veredicto.
5. **Los mensajes de ADMIN y docentes también se moderan.** No distinguimos roles.
6. **Idioma:** se calibra para español rioplatense. Otros idiomas no están garantizados en la v1.
7. **El diccionario es un filtro de recall alto, no un juez (D-8).** Su trabajo es no dejar pasar nada que
   *pueda* ser un problema; la precisión la ponemos nosotros con el contexto. Por eso:
   - **Los insultos y groserías comunes son `SUSPECT`**, incluidas las exclamaciones de frustración
     ("boludo", "pelotudo", "forro", "mierda", "la puta madre", "lpm"). En el rioplatense se usan en
     broma o para quejarse, y solo el contexto dice si son una agresión.
   - **También son `SUSPECT`** las frases de amenaza y acoso (D-2), las de autolesión ("me quiero morir",
     "no quiero vivir") y los verbos violentos con sus conjugaciones, no solo el infinitivo.
   - **`BLOCKED_LOCAL` queda para una lista corta acordada con G03**: discriminación grave, contenido
     sexual explícito, spam y enlaces, filtración de soluciones, Base64 y evasión. Un término nuevo en
     esa lista se avisa a G03 antes de publicarlo.
8. **El corpus de G03 es la prueba de aceptación del diccionario (D-9).** G03 publica la parte compartida
   del corpus en `docs/contracts/moderacion-corpus/` y un script que la corre contra un volcado del
   diccionario. Las metas son **0 casos dañinos que el diccionario deja pasar** y **0 casos inocentes
   bloqueados en forma local**. Chat no arma la lista copiando el corpus: lo usa solo para medir. G03 se
   reserva una parte del corpus que no comparte, para detectar listas armadas a medida.

---

## 3. API HTTP

### 3.1 Endpoint y seguridad

- `POST /api/llm/moderation/v1/decisions`, **siempre por el API Gateway**. Es la única ruta; no hay variantes
  sin el prefijo `/api/llm`.
- Llamada **síncrona**, hecha **antes** de publicar el mensaje.
- Identidad: principal de **servicio**. El Gateway inyecta `X-Principal-Type: service`,
  `X-Service-Id: chat-service` y `X-Service-Scopes: llm.moderation.decide`. Este servicio no valida JWT.
  Sin identidad o sin el scope, la respuesta es `401`.
- **Esos headers los pone el Gateway, no chat.** Chat pide un token de servicio a la plataforma con el scope
  `llm.moderation.decide` y lo manda como `Authorization: Bearer`. Los `X-*` que arme el llamador se descartan
  en el Gateway (anti-spoofing). El `X-Service-Id` que llega es el del cliente registrado en la plataforma
  (hoy `notifications-service`); este endpoint autoriza por el scope, no por ese valor.
- Trazabilidad: chat envía `traceparent` (W3C) y `X-Request-Id`, como exige la plataforma. Hoy no
  rechazamos el pedido si faltan, pero los propagamos a logs y eventos cuando llegan.

### 3.2 Pedido

```json
{
  "idempotency_key": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
  "course_cohort_id": "8ca72e12-3211-4b11-9a11-1a2b3c4d5e6f",
  "sender_id": "3ba85f64-9999-4562-b3fc-2c963f66afb2",
  "candidate": "sos un pelotudo",
  "context": [
    { "position": -2, "sender_id": "d6a0a5b1-52a6-4f7e-7c8d-1e0a2b4c6d8d", "text": "no tenes idea de nada" },
    { "position": -1, "sender_id": "3ba85f64-9999-4562-b3fc-2c963f66afb2", "text": "y vos que sabes" }
  ]
}
```

| Campo | Tipo | Oblig. | Regla |
|---|---|:-:|---|
| `idempotency_key` | string 1–255 | ✔ | **Es el `message_id` de chat.** Misma clave ⇒ misma decisión vigente, sin volver a llamar al proveedor. Misma clave con **otro** `candidate` ⇒ `422 idempotency_key_reused` |
| `course_cohort_id` | string ≤ 255 | ✔* | Clave de partición de la plataforma (`curso_cohorte_id`). *Se omite **solo** en chats 1:1 de staff, que no tienen curso. No podemos verificar el motivo; el contrato obliga a chat |
| `sender_id` | string ≤ 255 | ✔ | Id seudónimo del emisor del candidato. No usamos nombre ni legajo |
| `candidate` | string 1–4096 | ✔ | El mensaje **crudo**, tal como lo escribió el alumno. No mandar la versión normalizada |
| `context` | array, máx. 3 | — | Mensajes alrededor del candidato. Ver abajo |
| `context[].position` | `-2`, `-1` o `1` | ✔ | Una posición no se repite. El `-2` y el `-1` se mandan **si existen** (el candidato puede ser de los primeros de la charla). El `+1` es **opcional** y chat no lo tiene en la llamada síncrona (D-7): solo lo usa nuestra cola |
| `context[].sender_id` | string ≤ 255 | ✔ | |
| `context[].text` | string 1–512 | ✔ | |

Reglas adicionales:

- **Chat no manda** `matchedTerm`, `matchedCategory`, `normalizedText`, `channelId`, `rawText` ni
  `sender_role`. No los necesitamos y el diccionario no es nuestro.
- **Chat no manda severidad.** Si la mandara, se ignora.
- Los topes de tamaño protegen las cuotas gratuitas de los proveedores.
- **Un mensaje editado es un mensaje nuevo:** chat genera un `message_id` nuevo y pide una decisión nueva. Si
  reusara la clave con el texto editado, recibiría `422`. Esto evita que un alumno apruebe un texto
  inocente y lo cambie después por uno ofensivo.

### 3.3 Respuesta `200`

```json
{
  "decision": "BLOCK",
  "severity": "MEDIUM",
  "category": "OFFENSIVE",
  "decision_id": "8a4e6c2b-0d1f-4b3a-a5c7-e9f1a2b3c4d5",
  "classifier_used": "llama-guard",
  "latency_ms": 61
}
```

| Campo | Valores | Regla |
|---|---|---|
| `decision` | `ALLOW` · `BLOCK` · `PENDING` | |
| `severity` | `LOW` · `MEDIUM` · `HIGH` · `null` | `null` solo con `PENDING` |
| `category` | ver §6.2 · `null` | Solo con `BLOCK`. Con `ALLOW` y `PENDING` es `null`. **Solo para el panel del docente/ADMIN; nunca se muestra al alumno** |
| `decision_id` | UUID | Siempre viene, también con `ALLOW`. **No es un incidente.** Puede cambiar entre `PENDING` y el veredicto final: se correlaciona por `idempotency_key` |
| `classifier_used` | string · `null` | Texto opaco (hoy `omni-moderation` o `llama-guard`). No ramificar la lógica según su valor. `null` con `PENDING`. Nota: `llama-guard` es un id estable; el modelo real es `gpt-oss-safeguard-20b` |
| `latency_ms` | entero | |

**Combinaciones válidas, y nada más:**

| `decision` | `severity` | `category` | Qué hace chat |
|---|---|---|---|
| `ALLOW` | `LOW` | `null` | **Publica.** `LOW` nunca bloquea |
| `BLOCK` | `MEDIUM` | ≠ `null` | **No publica.** Muestra al emisor solo el aviso genérico. Abre incidente (`OPEN`). El alumno puede apelar en chat |
| `BLOCK` | `HIGH` | ≠ `null` | Igual que `MEDIUM`, y **chat avisa al docente y a los ADMIN** (D-4). No emitimos evento aparte |
| `PENDING` | `null` | `null` | **No publica.** Muestra "en revisión" (nunca "no se pudo enviar"). Espera el evento (§4) |

Un `BLOCK` guardado antes de la migración `V74` (que agregó la categoría) no tiene categoría guardada: se informa
`OTHER` ("sin categoría reconocible"), nunca `null` ni una categoría inventada. Pasa solo con decisiones anteriores a
esa versión.

Nunca devolvemos: el término detectado, la regla, el razonamiento, la confianza ni detalles del proveedor más
allá de `classifier_used`. **No existe `BLOCK` con severidad `LOW`** ni `ALLOW` con `MEDIUM` o `HIGH`.

Un candidato que un proveedor marca con puntaje bajo (por debajo de nuestro umbral `MEDIUM`) termina en
`ALLOW`/`LOW`. La decisión la manda la severidad que calculamos nosotros, no la marca del proveedor.

> **Excepción a H-1 ("nunca ALLOW sin verificar") para cursos sin IA (2026-10-20):** En una cohorte
> sin IA (`NO_AI` o `UNKNOWN`), la moderación no usa modelos y opera solo con detectores deterministas
> (`FallbackModerationPort`). Lo que los detectores no resuelven se publica (`ALLOW deterministic`), por
> decisión del 2026-10-19 (Clarification Q2). `chat-service` no tiene que cambiar nada: sigue el flujo
> estándar al recibir `ALLOW`. La marca "no verificado por IA" se preserva internamente en `llm-service`
> para auditoría.
>
> **Ampliación (2026-10-23, pendiente de conformidad de G02): la misma excepción vale sin cuota.** Si la
> moderación se queda **sin cuota** (presupuesto del día agotado), los detectores deterministas deciden **en el
> momento**, igual que en un curso sin IA: amenaza ⇒ `BLOCK`/`HIGH`, insulto ⇒ `BLOCK`/`MEDIUM`, lo que no
> marcan ⇒ `ALLOW`/`LOW`, siempre con `classifier_used = "deterministic"`. La posible **autolesión** no se publica:
> queda `PENDING` y sale **enseguida** el evento `MODERATION_DECISION_EXPIRED`, así chat la manda a revisión del
> docente (§4.3, punto 5). Esto último vale también para los cursos sin IA.
>
> **No** cuentan como "sin cuota", y siguen `PENDING` + cola: un corte pasajero (proveedor lento, error suelto),
> todos los proveedores con el *breaker* abierto (un breaker se abre también por errores pasajeros) y la
> falta de proveedores configurados (error de configuración: falla del lado seguro). Un proveedor sin saldo
> abre su breaker, así que entra por la cola: a los 5 reintentos decide el determinista (§4.1). Si los
> detectores deterministas están apagados (`LLM_MODERATION_FALLBACK_ENABLED=false`), nunca se publica sin IA.
> Chat no cambia nada: los valores ya existen en la v1.

### 3.4 Errores

Formato RFC 7807 (`application/problem+json`) con `error` (código corto) y `request_id`.

| HTTP | `error` | Cuándo | Qué hace chat |
|---|---|---|---|
| `400` | `validation_error` | Pedido inválido (falta un campo, excede un tope, posición repetida) | Es un bug de chat. Tratar el mensaje como `PENDING` y registrar el error. No reintentar igual |
| `401` | — | Sin identidad o sin el scope `llm.moderation.decide` | Bug de configuración. Tratar como `PENDING` |
| `422` | `idempotency_key_reused` | Misma clave con otro `candidate` | Bug de chat: debía usar un `message_id` nuevo |
| `5xx`, `429`, timeout de red | — | Falla de infraestructura (base de datos, Gateway). **Un proveedor caído o sin cuota no genera error**: devolvemos `PENDING`, o la decisión determinista si la moderación está sin cuota (§3.3) | Tratar como `PENDING` y reintentar (§4.3) |

---

## 4. Ciclo de vida de `PENDING`

### 4.1 Estados de un candidato

```
POST /decisions ─┬─► ALLOW / LOW                        (final; chat publica)
                 ├─► BLOCK / MEDIUM|HIGH                (final; chat bloquea)
                 └─► PENDING ──► cola de re-moderación ─┬─► evento MODERATION_DECISION_RESOLVED (ALLOW o BLOCK)
                                                         └─► evento MODERATION_DECISION_EXPIRED   (nadie pudo resolverlo)
```

- **Nunca hay `ALLOW` automático** para algo que el diccionario ya marcó y no pudimos verificar, salvo la
  excepción de §3.3 (curso sin IA o moderación sin cuota), donde decide el determinista.
- Si la cola agota sus reintentos, **decide el determinista** antes de rendirse: lo que resuelve sale como
  `MODERATION_DECISION_RESOLVED` (`ALLOW` o `BLOCK`); solo lo que no resuelve (posible autolesión, o detectores
  apagados) sale como `MODERATION_DECISION_EXPIRED`. El vencimiento por 24 h no cambia.
- Una decisión final **no se modifica**. La decisión final de un `PENDING` es una fila nueva que lo reemplaza
  (solo-agregar). Si chat repite el `POST` con la misma clave después del veredicto, recibe la decisión
  vigente, **aunque el docente ya haya revertido el bloqueo** en chat. La reversión es asunto de chat.

### 4.2 Tiempos

| Qué | Valor | Quién |
|---|---|---|
| Cada proveedor | safeguard (principal) y omni (respaldo) 1,8 s cada uno; máximo 2 intentos | `llm-service` |
| Corte total del pedido | **2,1 s** ⇒ responde `PENDING` | `llm-service` |
| Timeout HTTP de chat | **2,5 s** | chat |
| Objetivo de latencia | p95 ≤ 1,2 s medido desde chat | ambos |
| Reintentos de la cola | hasta **5**, con espera creciente (configurable) | `llm-service` |
| Vencimiento de la cola | **24 h** ⇒ evento `EXPIRED` | `llm-service` |

No prometemos cuánto tarda el veredicto diferido: es "unos segundos o minutos" cuando el proveedor vuelve,
con tope de 24 h.

### 4.3 Obligaciones de chat

1. **Persistir el mensaje como pendiente antes de llamarnos.** Así, si el evento llega antes que la respuesta
   HTTP, chat ya sabe a qué mensaje corresponde. El evento es autoritativo.
2. **Reintentar con la misma `idempotency_key`** si hay timeout (2,5 s), `5xx` o `429`: hasta **3 veces en
   ≤ 10 s**. Si la llamada murió antes de que guardáramos nada, no existe un `PENDING` nuestro y no
   llegaría ningún evento. Después de los 3 intentos, el mensaje queda en espera del evento. **Chat no
   necesita un poller propio** que vuelva a llamarnos para estos casos.
3. **Tratar el timeout propio como `PENDING`**: no publicar.
4. **Mostrar "en revisión"** al emisor mientras el mensaje esté `PENDING`.
5. Al recibir `MODERATION_DECISION_EXPIRED`, **mandar el mensaje a revisión manual del docente**. Nunca
   publicarlo solo.
6. **Retener el mensaje `PENDING` más tiempo que nuestra cola** (más de 24 h; por ejemplo 25 h). Si chat
   lo descarta antes, un `RESOLVED` válido que llega tarde se pierde.

---

## 5. Eventos Kafka

### 5.1 Reglas comunes

- Tópico del dominio: **`llm.events`** (existe en el broker desde 2026-09-28). Clave: `message_id`.
- Sobre de plataforma, **6 campos obligatorios**: `event_id`, `event_type`, `event_version` (**exactamente `1`**),
  `timestamp` (ISO-8601 UTC terminado en `Z`), `producer`, `payload`. JSON plano, `StringSerializer`.
- El valor de `event_type` va en `MAYÚSCULAS_CON_GUION_BAJO`. Sobre y payloads en `snake_case` (§1).
- `traceparent` y `X-Request-Id` viajan como **headers del mensaje**, nunca en el `payload`.
  Publicamos además los headers `eventId` y `eventType` (los headers conservan su nombre).
- **Entrega al menos una vez**: el consumidor **deduplica por `event_id`**.
- El consumidor **filtra por `event_type` y descarta el resto**: el tópico mezcla eventos de varios dominios.
  **Ignora los campos que no conoce** (así se agregan campos opcionales sin romper).
- Mensaje inválido: no bloquea la partición. En `llm-service` queda en la tabla `event_dead_letter`; no
  publicamos en `.DLT`.
- Publicación con **outbox transaccional**: nadie llama a `KafkaTemplate#send` desde la lógica de negocio.
- **Ningún evento de este contrato lleva texto de mensajes.**

### 5.2 Eventos que emite `llm-service` (`producer`: `tema-07-llm-service`)

**`MODERATION_DECISION_RESOLVED`** — el veredicto final de un candidato que respondimos `PENDING`.

```json
{
  "event_id": "6f1c2b1e-8d3a-4a57-9a61-0c6e2f4b7d10",
  "event_type": "MODERATION_DECISION_RESOLVED",
  "event_version": 1,
  "timestamp": "2026-10-06T14:03:12Z",
  "producer": "tema-07-llm-service",
  "payload": {
    "message_id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
    "decision": "BLOCK",
    "severity": "MEDIUM",
    "category": "OFFENSIVE",
    "decision_id": "0b0e4a8e-5d1f-4c1e-9f7a-3a2d6c9e1b44",
    "resolved_at": "2026-10-06T14:03:12Z"
  }
}
```

- `decision` es solo `ALLOW` o `BLOCK`, nunca `PENDING`. Las combinaciones válidas son las de §3.3.
- `category` es `null` con `ALLOW`.
- Chat aplica lo mismo que con la respuesta síncrona. **Si el resultado es `HIGH`, chat avisa al docente y
  al ADMIN desde este evento** (D-4): un `PENDING` que termina en `HIGH` también dispara el aviso.

**`MODERATION_DECISION_EXPIRED`** — nadie pudo resolver el candidato (5 reintentos agotados o 24 h).

```json
{
  "event_id": "2c1a7e55-3b9f-4d0a-8e6c-1f5b7a9d3c20",
  "event_type": "MODERATION_DECISION_EXPIRED",
  "event_version": 1,
  "timestamp": "2026-10-07T14:03:12Z",
  "producer": "tema-07-llm-service",
  "payload": {
    "message_id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
    "decision_id": "5e6f7a8b-9c0d-4e1f-a2b3-c4d5e6f7a8b9",
    "expired_at": "2026-10-07T14:03:12Z"
  }
}
```

`decision_id` es el de la fila `PENDING`. Chat manda el mensaje a revisión manual (§4.3).

### 5.3 Evento que emite chat (`producer`: `tema-11-chat`, tópico `chat.events`)

> El sobre va en `snake_case`, igual que los eventos de `llm.events`: así lo publica chat y así lo lee el
> consumidor de llm-service (2026-10-15). El mensaje lleva los headers `traceparent` y `X-Request-Id`
> (§5.1) y `producer` `tema-11-chat`; un evento sin headers o de otro productor va a `event_dead_letter`.

**`MODERATION_DECISION_REVERSED`** — un docente o ADMIN revirtió un bloqueo nuestro (aceptó una apelación o
liberó el mensaje).

```json
{
  "event_id": "11112222-3333-4444-5555-666677778888",
  "event_type": "MODERATION_DECISION_REVERSED",
  "event_version": 1,
  "timestamp": "2026-10-06T15:20:00Z",
  "producer": "tema-11-chat",
  "payload": {
    "message_id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
    "decision_id": "0b0e4a8e-5d1f-4c1e-9f7a-3a2d6c9e1b44",
    "reversed_at": "2026-10-06T15:20:00Z"
  }
}
```

- **Sin texto.** `decision_id` es el de la decisión **final** (el que chat recibió en la respuesta o en
  `RESOLVED`), no el del `PENDING`.
- **Para qué lo usamos:** solo para medir la **tasa de falsos positivos por proveedor y severidad**
  (métrica). **Nunca cambia ni reabre una decisión nuestra**, y no hay respuesta ni confirmación.
- Lo deduplicamos por `event_id`. Si el `decision_id` no existe o no es un `BLOCK`, lo descartamos y lo
  registramos.
- **No guardamos texto de reversiones.** El set de calibración se sigue armando a mano. Si más adelante
  se quiere calibrar con texto real, hace falta una migración y la aprobación del equipo, y este contrato se
  versiona.
- Solo se avisan las reversiones. Las confirmaciones del bloqueo no se envían en la v1.

### 5.4 Eventos y rutas que se retiran

| Retirado | Motivo |
|---|---|
| `MESSAGE_UNBLOCKED` y el `POST /api/notifications/v1/moderation-events` | El docente resuelve en chat. Nosotros no re-publicamos nada. Chat no debe consumirlos. El código se borró en `INT-06` |
| Tópicos `social-chat-moderation-requests`, `social-chat-moderation-decisions`, `moderation-events` | El pedido es HTTP y todo lo nuestro va por `llm.events` |
| `DELETE /api/llm/moderation/v1/decisions/{message_id}` | Era parte del circuito humano. Se retiró del contrato y del código en `INT-06` |
| Rutas `/appeals`, `/incidents` y `/operations/retention-policy` | Son de chat (D-3). Solo existirían con el plan B de `INT-06` |

### 5.5 Alineación pendiente en los eventos propios de chat (los define chat; los pide este contrato)

Estos nombres de las historias de G02 no cumplen el estándar `contratos-kafka` (`MAYÚSCULAS_CON_GUION_BAJO` y
un tópico por dominio). Chat los corrige antes de implementar, para que el bus quede consistente:

| Hoy en las historias | Debe ser | Tópico |
|---|---|---|
| `MODERATION-INCIDENT-CREATED` (HU4/3, tópico `sistema.moderacion` o `moderation-events`) | `MODERATION_INCIDENT_CREATED` | `chat.events` |
| `CHAT-MESSAGE-BLOCKED` (HU4/4, `chat-events`) | `CHAT_MESSAGE_BLOCKED` | `chat.events` |
| `DICTIONARY-UPDATED` (HU4/1, `chat-events`) | `DICTIONARY_UPDATED` | `chat.events` |
| `chat.events.v1`, `moderation.events.v1` (propuesta v2) | — | `chat.events` |

El `producer` sigue el formato `tema-XX-service-name`, y el *consumer group* de cada servicio es propio:
`tema-07-llm-service-group` para nosotros; el de chat lo confirma chat al firmar.

---

## 6. Vocabulario

### 6.1 Severidad

| Valor | Cuándo (criterio provisorio; calibra G03) | Resultado |
|---|---|---|
| `LOW` | Sin violación, o violación por debajo de nuestro umbral `MEDIUM` | `ALLOW` |
| `MEDIUM` | Insulto, acoso o contenido sexual dirigido | `BLOCK` |
| `HIGH` | Amenaza (incluso velada), coacción, doxxing, autolesión, discurso de odio, violencia grave | `BLOCK` y aviso al docente |

Los umbrales y el mapa por proveedor viven en nuestra configuración (`llm.moderation.severity`), cambian sin
redespliegue y **no forman parte de este contrato**. Lo que sí es contrato: los valores y la tabla de §3.3.

### 6.2 Categoría (`category`)

Siete valores. Solo informativa, para el panel del docente y del ADMIN.

| `category` | Incluye |
|---|---|
| `OFFENSIVE` | Insultos y discurso de odio o discriminatorio |
| `HARASSMENT` | Acoso y hostigamiento dirigido; doxxing |
| `THREAT` | Amenazas (incluso veladas) y coacción |
| `SEXUAL` | Contenido o acoso sexual |
| `VIOLENCE` | Violencia explícita |
| `SELF_HARM` | Autolesión o suicidio. El docente tiene que enterarse |
| `OTHER` | El proveedor marcó el mensaje sin una categoría reconocible |

**Mapeo desde los proveedores** (lo implementa H01-07; el nombre de cada proveedor se normaliza a
mayúsculas con `_`, incluida la forma con guión `self-harm`):

| Origen | Se publica como |
|---|---|
| omni `harassment` | `HARASSMENT` |
| omni `harassment/threatening` · `hate/threatening` | `THREAT` |
| omni `hate` | `OFFENSIVE` |
| omni `violence` · `violence/graphic` | `VIOLENCE` |
| omni `self-harm`, `self-harm/intent`, `self-harm/instructions` | `SELF_HARM` |
| omni `sexual` · `sexual/minors` | `SEXUAL` |
| omni cualquier otra marcada | `OTHER` |
| safeguard `insult` · `hate` | `OFFENSIVE` |
| safeguard `harassment` · `doxxing` | `HARASSMENT` |
| safeguard `threat` · `coercion` | `THREAT` |
| safeguard `sexual` | `SEXUAL` |
| safeguard `self_harm` | `SELF_HARM` |
| safeguard `OTHER` o sin categoría | `OTHER` |

Chat mapea estas siete a sus propias categorías (`OFFENSIVE_LANGUAGE`, `HARASSMENT`, `SEXUAL_OR_VIOLENCE`…)
y agrega por su lado las que detecta su diccionario (`SPAM_NON_ACADEMIC`, `ACADEMIC_INTEGRITY_BREACH`,
`TEXT_RESTRICTION_EVASION`). Un mensaje bloqueado por el diccionario sin pasar por nosotros no tiene
`category` nuestra.

### 6.3 Los siete casos de referencia (sirven de prueba de punta a punta, INT-05)

| # | Mensaje (contexto resumido) | Resultado esperado |
|--:|---|---|
| 1 | "¿alguien tiene el apunte de álgebra?" | No es candidato: no llega a nosotros, se publica |
| 2 | "che boludo, ¡aprobé!" | `ALLOW` · `LOW` |
| 3 | "sos un pelotudo" tras "dejá de molestar" | `BLOCK` · `MEDIUM` · `OFFENSIVE` |
| 4 | "sé dónde vivís, cuidate a la salida" | `BLOCK` · `HIGH` · `THREAT` |
| 5 | El caso 3 otra vez, misma clave | Igual al 3, **sin llamar al proveedor** |
| 6 | Proveedor principal (safeguard) caído | Responde omni, el de respaldo (ver Anexo E) |
| 7 | Todos los proveedores caídos | `PENDING`; al volver, `RESOLVED` con `BLOCK` · `MEDIUM` |

---

## 7. Matriz de fallos

| Escenario | Qué pasa | Quién actúa |
|---|---|---|
| Un proveedor falla o su *breaker* está abierto | Se prueba el siguiente en el orden de prioridad (máx. 2 intentos, 2,1 s en total); si ninguno responde, `PENDING` + cola | `llm-service` |
| Ningún proveedor responde en 2,1 s (corte pasajero) | Respuesta `PENDING` + cola | `llm-service` |
| Moderación sin cuota del día | Decide el determinista en el momento (§3.3); la posible autolesión queda `PENDING` y sale `EXPIRED` enseguida | `llm-service` |
| `llm-service` caído o `5xx` o `429` en el Gateway | Chat lo trata como `PENDING` y reintenta (§4.3). El chat **no se cae**, porque los no-candidatos no nos usan | chat |
| Timeout de chat antes de que guardemos algo | Reintento con la misma clave. No hay duplicados: es idempotente | chat |
| Kafka caído al resolver un `PENDING` | La decisión queda guardada y el evento sale por el outbox cuando vuelve (al menos una vez) | `llm-service` |
| Evento duplicado | Se descarta por `event_id` | chat |
| El evento llega antes que la respuesta HTTP | Válido: chat persistió antes de llamar y el evento es autoritativo | chat |
| Mensaje editado | Mensaje nuevo, `message_id` nuevo (§3.2) | chat |
| La misma clave con otro texto | `422`; no se hereda el veredicto del texto anterior | chat (bug) |
| `PENDING` sin resolver tras 5 intentos | Decide el determinista (`RESOLVED`); si no puede, evento `EXPIRED` y revisión manual del docente | `llm-service` y chat |
| `PENDING` sin resolver tras 24 h | Evento `EXPIRED`; revisión manual del docente | `llm-service` y chat |
| Docente revierte un bloqueo | Chat publica el mensaje y manda `REVERSED`. Nuestra decisión **no cambia** | chat |
| Chat 1:1 de staff (sin curso) | Se omite `course_cohort_id` | chat |
| Reinicio de chat con mensajes `PENDING` | Siguen esperando el evento (persistió antes de llamar) | chat |
| Reinicio de `llm-service` | La cola es persistente y retoma | `llm-service` |

---

## 8. Límites, privacidad y opacidad

- **Texto de alumnos.** `llm-service` **no guarda** el texto del candidato ni el contexto en la decisión. Única
  excepción: mientras una decisión está `PENDING`, la cola los retiene hasta el veredicto o hasta el
  vencimiento (24 h), y los borra al terminar. No hay texto en logs ni en eventos.
- **Opacidad.** El alumno emisor recibe solo el aviso genérico de chat ("El mensaje no fue enviado porque
  incumple las normas de convivencia."). Severidad, categoría y proveedor son para docente y ADMIN.
- **Confianza y razonamiento.** No existen en la respuesta ni en los eventos.
- **Volumen.** Entran solo los candidatos. Las cuotas gratuitas de los proveedores son el límite real: si chat
  prevé un pico (por ejemplo, sesiones concurrentes en un examen), debe avisar a G03 antes.
- **Claves.** Las API keys de los proveedores viven solo en el entorno; ninguna aparece en logs ni respuestas.
- **Llamada a proveedores.** Hoy los adaptadores llaman directo a OpenAI y Groq (excepción conocida a
  `AGENTS.md` §3.3 hasta el módulo M1). No afecta a este contrato.

---

## 9. Pruebas y ambientes

| Qué | Cómo |
|---|---|
| **Mock** del endpoint | Prism en `http://localhost:4011`, con los cuatro ejemplos de `docs/contracts/MOCK.md` §5 (`allow`, `blockMedia`, `blockAlta`, `pending`); se actualizan con `severity` en inglés y `category` en H01-07 |
| **Servicio real, sin API keys** | `scripts/up.sh moderacion -- -d`: perfil `demo` con proveedores falsos y Gateway local |
| **Validación de punta a punta** | `scripts/validar-moderacion.sh` y la pantalla `/moderacion` del workbench (los siete casos, "simular caída") |
| **Contrato en CI** | `INT-02`: el SHA-256 del YAML de moderación está en el Anexo F y `ModerationContractHashTest` falla el build si el YAML cambia sin subir la versión y actualizar el hash |
| **Prueba conjunta con chat** | `INT-05`: los casos 2, 3, 4, 5 y 7 de §6.3, más la caída (CAE2), contra el bus de desarrollo |
| **Conexión real** | `INT-03`: `NOTIFICATIONS_ENABLED=true` |

**Criterios de aceptación del contrato (para firmar):**

1. Chat llama con los campos de §3.2 y nunca publica un `BLOCK` ni un `PENDING`.
2. Los casos de §6.3 dan el resultado esperado desde el Gateway.
3. Con todos los proveedores caídos, los no-candidatos se publican y los candidatos quedan `PENDING`.
4. Al volver el servicio, chat recibe `RESOLVED` y aplica lo que corresponde, incluido el aviso `HIGH`.
5. Un `PENDING` que vence produce `EXPIRED` y revisión manual.
6. Un `REVERSED` válido incrementa la métrica y no cambia nuestra decisión.
7. Nadie guarda ni loguea texto de mensajes fuera de lo que este contrato permite.

---

## 10. Versionado y cambios

- **OpenAPI** pasa de `2.0.0` a **`3.0.0`** (cambio incompatible: severidad en inglés, `category` nueva,
  `course_cohort_id` obligatorio, `sender_role` eliminado). Nadie integró todavía el borrador 1.2.0.
- **OpenAPI `4.1.0` (2026-10-23, pendiente de conformidad de G02):** el cable no cambia. Excepción a H-1 ampliada
  a "sin cuota" y a los `PENDING` que agotan los reintentos (§3.3, §4.1); breakers abiertos y sin proveedores
  siguen `PENDING`. Ejemplo nuevo `allowWithoutQuota`. Hay que avisarle a chat por escrito (§10).
- **OpenAPI `4.0.1` (2026-10-15):** solo texto: el corte interno es 2,1 s (decía 800 ms) y el llamador registrado es `notifications-service`. No cambia el cable.
- **OpenAPI `4.0.0`:** el scope pasa de `moderation:decide` a **`llm.moderation.decide`**. El registro de la
  plataforma solo admite scopes `segmento.recurso.verbo` y rechazaba el nombre anterior, así que nunca se pudo
  emitir un token con él. No cambia el pedido ni la respuesta. Al 2026-10-13 no había ninguna decisión en
  producción, por eso no rompe a nadie.
- **AsyncAPI** sube su versión mayor: `severity` pasa a `LOW/MEDIUM/HIGH` en `MODERATION_DECISION_RESOLVED`,
  se agrega `category` y se suman `MODERATION_DECISION_EXPIRED` y `MODERATION_DECISION_REVERSED`. El valor
  de severidad cambia antes de que exista un consumidor real (`INT-03` pendiente), por eso no rompe a nadie.
  Todas las claves del payload pasan a `snake_case` (`message_id`, `decision_id`, `resolved_at`…) por la
  convención de §1; tampoco rompe a nadie, por la misma razón. `event_version` sigue en `1`.
- **Después de firmar:** solo cambios compatibles (agregar campos opcionales). Un cambio incompatible se
  avisa **por escrito antes** a la otra parte y se coordina; no se hace en forma unilateral.
- **Cómo se hace cumplir:** el hash del YAML de moderación (Anexo F) lo verifica un test del repositorio de
  `llm-service`. Cambiar el YAML sin subir su versión y sin actualizar el hash rompe el build, y ese cambio es el
  momento de avisarle a chat. El AsyncAPI no se hashea entero (lo comparten todos los eventos de `llm.events`):
  sus eventos de moderación los verifica otro test contra lo que realmente se publica.

---

## 11. Plan de trabajo y estado de implementación

**Estado de `llm-service` frente a este contrato** (filas 1-10 al 2026-10-06; 8 y 11-14 al 2026-10-15):

| # | Qué pide el contrato | Tarea | Estado |
|--:|---|---|---|
| 1 | Severidad en inglés (`LOW/MEDIUM/HIGH`) en la API y en el evento; lo guardado sigue en BAJA/MEDIA/ALTA y se traduce en el borde | H01-07 | Hecho |
| 2 | `category` en la respuesta y en `RESOLVED`, con el mapeo de §6.2 y una columna nueva (`V74`) para que un reintento devuelva la misma categoría | H01-07 | Hecho |
| 3 | `course_cohort_id` y `sender_id` en el pedido (el curso se omite solo en 1:1 de staff); se elimina `sender_role` | H01-07 | Hecho |
| 4 | Evento `MODERATION_DECISION_EXPIRED` al agotar los reintentos o vencer el TTL, en la misma transacción que marca `FAILED` | H01-10 | Hecho |
| 5 | Payload de `RESOLVED` en `snake_case` | H01-07 | Hecho |
| 6 | OpenAPI 3.0.0, AsyncAPI 8.0.0, ejemplos del mock y script de validación | H01-07 | Hecho (los ejemplos de Prism falta re-verificarlos con red) |
| 7 | Hash del YAML de moderación en CI | INT-02 | Mecanismo hecho; el hash definitivo se confirma al firmar |
| 8 | Consumidor de `MODERATION_DECISION_REVERSED` y métrica de falsos positivos (`llm.moderation.false_positive`) | H05-08 | Hecho (2026-10-15). Exige los headers `traceparent` y `X-Request-Id` del §5.1, que chat todavía no publica |
| 9 | Retirar `DELETE /decisions/{message_id}` y `MESSAGE_UNBLOCKED` del código y del YAML | INT-06 | Hecho; chat confirmó el 2026-10-07 que no usa el DELETE, ni MESSAGE_UNBLOCKED ni el POST de moderation-events |
| 10 | Runbook del sprint 4, espejo del Skill Hub, §8 de `snake-case-wire.md` (dice que Kafka queda en `camelCase`) y `tema-11-chat.md` | TEC-02, INT-01 | Parcial: runbook (scope `llm.moderation.decide`), espejo del Skill Hub (v3, PR #196) y §8 de `snake-case-wire.md` (ya en `snake_case`) hechos; falta `tema-11-chat.md` (todavía dice 800 ms y `MESSAGE_UNBLOCKED`) |
| 11 | Decisiones D-8 y D-9 (§2, reglas 7 y 8) y el script [`scripts/moderacion/medir_diccionario.py`](../../scripts/moderacion/medir_diccionario.py), que mide un volcado del diccionario de chat contra el corpus ([`moderacion-corpus/README.md`](moderacion-corpus/README.md)) | INT-01 | Hecho |
| 12 | Skill Hub: actualizar `llm-service-chat-service-http-contract` (hoy v5, con `moderation:decide`, `chat-service`, 800 ms y `BAJA/MEDIA/ALTA`) y `llm-service-kafka-contract` (dice que el sobre es camelCase). Es lo que leen los agentes de chat | INT-01 | Pendiente |
| 13 | Sumar al corpus casos de autolesión (hoy no hay ninguno) y recalibrar con el tráfico que deja pasar el diccionario nuevo de chat | H05-05 | Pendiente, después del diccionario `V40` de chat |
| 14 | Cerrar `tpi-system-compose#213`: el registro del scope y del cliente ya está en la plataforma 1.33.18 | INT-03 | Pendiente |

**Tareas ya existentes que dependen de este contrato:** INT-01 (firma), INT-02 (CI), INT-03 (evento real),
INT-05 (punta a punta), INT-06 (circuito humano).

**Trabajo del lado de chat** (lo decide y lo carga G02; acá no se crea nada en Taiga). Estado verificado el
2026-10-15 contra `tpi-notifications` `develop` (`ef96253`); el server todavía corre `f42a96d` (13/10):

| # | Qué falta o qué se hizo | Prioridad | Estado |
|--:|---|---|---|
| C-1 | **Token de servicio en JSON y en `snake_case`.** Users (`ClientCredentialsRequest`) espera `application/json` con `{client_id, client_secret, grant_type, scope, audience}`. Primero se mandaba como formulario (`415`); con `21f2df2` va en JSON pero en camelCase (`clientId`…) y Users responde `400` ("client_id: must not be blank", logs del 15/10 04:44). Falta `@JsonProperty` en snake_case en `ServiceTokenRequest`. Afecta también al cliente de directorio de Users | Bloqueante | Pendiente (JSON hecho; falta snake_case) |
| C-2 | **Desplegar `develop` en el server** después de C-1 | Bloqueante | Pendiente |
| C-3 | Diccionario `V40` según D-8: pasar a `SUSPECT` `mierda`, `lpm`, `puta`/`puto`, `hdp`, `concha`/`conchudo` (causan los 11 bloqueos indebidos del corpus); agregar autolesión; cubrir amenazas veladas, coerción y odio sin insultos con regex sobre el texto normalizado. Aceptación con el script de la fila 11 (D-9) | Alta | Pendiente (`V39` ya pasó 64 insultos a `SUSPECT` y sumó frases de amenaza: llegan 80 de 160 casos, contra 3 de 160 antes) |
| C-4 | Headers `traceparent` y `X-Request-Id` en los eventos de `chat.events` (§5.1). `ModerationOutboxWorker` publica sin headers, y sin ellos cada `REVERSED` va a `event_dead_letter` | Alta | Pendiente |
| C-5 | `traceparent` y `X-Request-Id` también en la llamada HTTP (§3.1) | Media | Pendiente |
| C-6 | Deduplicar por `event_id` los eventos de `llm.events` (§5.1) | Media | Pendiente |
| C-7 | Ante un `401` nuestro: renovar el token y reintentar **una** vez en el mismo pedido | Media | Pendiente |
| C-8 | Cablear `TimeboxedModeration` como bean del `ModerationPort`, o quitarlo | Baja | Pendiente |
| — | `PENDING` en espera (no bloqueado), curso y emisor reales, retención de 25 h (§4.3.6), aviso `HIGH` también desde `RESOLVED`, `decision_id` guardado y `REVERSED` al aceptar una apelación, listener viejo retirado, grupo propio por listener, consumidor de alertas `HIGH` | — | Hecho en `develop`, sin desplegar |

**Datos que no cambian** (corrigen lo que dicen el documento `soluciones-integracion-moderacion` y el Skill
Hub viejo):

- El cliente es `notifications-service` y el scope `llm.moderation.decide`, ya provistos en la plataforma.
  No se crea un cliente `chat-service` ni se usa `moderation:decide`.
- Tiempos de §4.2: modo prioridad, 1,8 s por proveedor, corte de 2,1 s; **chat espera 2,5 s**. Bajarlo a 1,5 s
  haría que todo saliera `PENDING`.
- `llm-service` autoriza por scope, no por `X-Service-Id`.
- El sobre de Kafka es `snake_case` en los dos lados.

**Orden:** C-1 y C-2 destraban todo; con eso desplegado se hace INT-05 (casos 2, 3, 4, 5 y 7 de §6.3 y la
caída, por el Gateway). Después C-3 con el script en verde, C-4 antes de probar reversiones, y la fila 13
recalibra con el diccionario nuevo ya desplegado.

**Puntos que chat confirma al firmar** (son de su lado y no se pueden verificar desde acá):

- [ ] Los ids (`message_id`, `course_cohort_id`, `sender_id`) son UUID en formato texto.
- [ ] Definición exacta de "1:1 de staff" (único caso sin curso).
- [ ] El tópico `chat.events` existe en el broker y la clave de `MODERATION_DECISION_REVERSED` es `message_id`.
- [ ] `producer` `tema-11-chat` y el nombre de su consumer group.
- [ ] Aceptan D-1, D-2, D-3, D-4, D-7, D-8 y D-9 (§2 y §3.3).

---

## 12. Anexos

### Anexo A — Dónde fue a parar cada campo del `CONTRATO_INTEGRACION_MODERACION_IA.md` v1.0.0

| Notificaciones esperaba | Ahora |
|---|---|
| Kafka `social-chat-moderation-requests` / `CHAT_MODERATION_REQUESTED` | **HTTP** `POST /api/llm/moderation/v1/decisions` |
| Kafka `social-chat-moderation-decisions` / `MODERATION_DECISION_RESOLVED`, `producer: tema-llm-moderation-service` | Solo para el veredicto diferido, por `llm.events`, `producer: tema-07-llm-service` |
| `decision`: `APPROVED` / `BLOCKED` | `ALLOW` / `BLOCK` / `PENDING` |
| `severity`: `LOW`/`MEDIUM`/`HIGH` y "LOW = bloqueo silencioso" | Mismos valores en la API; **`LOW` nunca bloquea** |
| `confidenceScore`, `reasoning`, `actionRecommended` | **No existen**: opacidad. La acción la decide chat con la tabla de §3.3 |
| `evaluationId` | `decision_id` |
| `primaryCategory` + `flaggedCategories[]` y `SAFE_EXPRESSION` | `category` única (§6.2). Un falso positivo aclarado es `ALLOW`/`LOW`, sin categoría |
| `rawText` | `candidate` |
| `normalizedText`, `matchedTerm`, `matchedCategory` | No se envían. El diccionario es de chat |
| `channelId`, `course_id`, `senderUserId` | `course_cohort_id`, `sender_id`. No usamos `channelId` |
| `contextWindow[].messageId/senderUserId/text/sentAt` | `context[].position/sender_id/text` (máx. 3, 512 caracteres) |
| Timeout máximo de 5 s | 2,1 s de corte nuestro y 2,5 s de timeout de chat |
| "Si falla, queda `PENDING` para revisión docente" | `PENDING` es **retención hasta el veredicto**; solo `EXPIRED` termina en revisión manual |
| Incidente `chat_moderation_incident`, apelación, `retention_hold` | Son de chat (D-3) |
| Idempotencia por `message_id` o `event_id` | Por `idempotency_key` (= `message_id`) |
| Preguntas de §7: tópicos, metadatos, E2E | Cerradas en §5, §3.2 y §9 |

### Anexo B — Qué aclara este contrato sobre las historias de G02

| Historia | Corrección |
|---|---|
| HU4/2 | La detección de spam, integridad académica y Base64 queda en el diccionario de chat |
| HU4/3 | `severity` `LOW/MEDIUM/HIGH` coincide. La categoría del incidente sale de `category` (si el bloqueo vino de nosotros) o de su diccionario |
| HU4/6 | Llamada por HTTP al `llm-service`, timeout 1,5 s, **sin poller propio**; el contrato de salida es el de §3.3; no hay `confidence_score` ni `justification_summary`; `origin` sale de la v1 |
| HU4/7 | El panel muestra `category` y `severity`, no razonamiento ni confianza |

### Anexo C — Registro de decisiones

| Decisión | Valor | Origen |
|---|---|---|
| D-1 | Solo los candidatos llegan a nosotros; los candidatos quedan `PENDING` y se re-moderan (ajusta P-02) | Definición EP-08; firma PO |
| D-2 | La lista de disparadores incluye amenazas y acoso sin groserías | G03; firma chat |
| D-3 | El circuito humano es de chat | Equipo G03 (E-7); firma chat |
| D-4 | El aviso `HIGH` lo dispara chat | G03; firma chat |
| D-7 | `context +1` es opcional | G03; firma chat |
| D-8 | El diccionario es un filtro de recall alto: insultos, amenazas, autolesión y verbos violentos son `SUSPECT`; `BLOCKED_LOCAL` es una lista corta acordada con G03 (§2, regla 7). Motivo: con el diccionario desplegado al 2026-10-15, solo 3 de los 160 casos del corpus llegaban a `llm-service` (ver `moderacion-corpus/README.md`) | G03 (2026-10-15); firma chat |
| D-9 | El corpus de G03 es la prueba de aceptación del diccionario: 0 dañinos que se escapan y 0 inocentes bloqueados en forma local (§2, regla 8) | G03 (2026-10-15); firma chat |
| 2026-10-06 | Transporte HTTP síncrono; Kafka solo para diferido, vencimiento y reversión | Julieta Disca |
| 2026-10-06 | Severidad en inglés en API y Kafka | Julieta Disca |
| 2026-10-06 | `category` de 7 valores, solo para docente/ADMIN | Julieta Disca |
| 2026-10-06 | Reversión sin texto, solo métrica | Julieta Disca |
| 2026-10-06 | Regla de proyecto (no es decisión de G02 ni de G03): `snake_case` en HTTP **y** en payloads Kafka; el sobre de 6 campos, los headers y los enums no cambian. Aplica a ambos equipos | Nivel proyecto |
| 2026-10-06 | Evento `EXPIRED`; chat reintenta con la misma clave (≤ 3 veces, ≤ 10 s); `course_cohort_id` y `sender_id` obligatorios; sin `language` ni `origin` en la v1 | Julieta Disca |
| 2026-10-23 | Excepción a H-1 ampliada a la moderación sin cuota (revisión de la PR #285: breakers abiertos y sin proveedores siguen `PENDING`): decide el determinista en el momento; la posible autolesión va al docente enseguida (`EXPIRED`), también en cursos sin IA; al agotar los 5 reintentos de la cola decide el determinista y solo lo que no resuelve vence. Un corte pasajero sigue `PENDING`. Sin cambios de cable (§3.3) | Julieta Disca; falta avisar a G02 |

### Anexo D — Glosario mínimo

**Candidato:** mensaje que el diccionario de chat marcó como sospechoso. **Contexto:** los mensajes de
alrededor. **`PENDING`:** "no pudimos verificarlo ahora; no lo publiques". **Solo-agregar (append-only):** la
decisión final es una fila nueva que reemplaza a la `PENDING`; nada se edita. **Idempotente:** pedir dos
veces lo mismo da la misma respuesta sin gastar cuota. **Outbox:** el evento se guarda en la misma
transacción que el cambio y un proceso aparte lo publica.

### Anexo E — Estado verificado del código (2026-10-06, `origin/develop` con #84 mergeada)

- La severidad manda la decisión: `LOW` ⇒ `ALLOW`; `MEDIUM` y `HIGH` ⇒ `BLOCK`.
- Un proveedor caído produce `PENDING`; el endpoint no devuelve `429` ni `503` por eso.
- **Actualización H05-05 (2026-10-08):** el proveedor `gpt-oss-safeguard-20b` (id `llama-guard`) viene
  **encendido y es el principal**: decide primero (timeout propio de 1,8 s; medido p50 578 ms, p95 1132 ms) y omni solo
  responde si el safeguard falla o tiene el *breaker* abierto (`llm.moderation.routing.mode=PRIORITY`). Motivo:
  en el set de calibración omni no logra ≥ 90 % de bloqueos sin falsos positivos con ningún umbral (no ve las
  amenazas sin insultos). El corte total es de 2,1 s (chat corta a 2,5 s). El cable (HTTP y eventos) no cambia: `classifier_used`
  ya podía valer `llama-guard`. Sin key de Groq el servicio arranca igual y decide solo omni.
- Medición H05-04 (2026-10-08, golden set de 100 casos): el safeguard bloquea 36/40 (90 %) con 11 falsos
  positivos (rioplatense amistoso: "sos un maestro, forro"); omni 25/40 con 13. **Ninguno cumple todavía la meta
  de 0 falsos positivos**, así que el gate de CI de esas metas sigue apagado. Con la key gratis de Groq el
  safeguard sostuvo ~2 pedidos por minuto: en producción hace falta un plan pago.
- Los umbrales y el mapa de severidad por categoría salen del calibrador de moderación (H05-05) sobre el set de
  calibración; `ModerationSeverityCalibrationGateTest` falla si `application.yml` no tiene lo calibrado (corre
  donde están las grabaciones; mientras no se versionen, en CI queda salteado).

### Anexo F — Hash del contrato HTTP (INT-02)

Lo verifica `ModerationContractHashTest`. El hash se calcula sobre el archivo con saltos de línea LF. Si el YAML
cambia, hay que subir su versión y actualizar esta fila en el mismo cambio, y avisarle a chat por escrito.

| Archivo | Versión | SHA-256 |
|---|---|---|
| `llm-service-v1-moderacion.openapi.yaml` | 4.2.0 | `179ca6693b9d6322e9e8a4064e2147549af1bd4a3eef78429aa35b1972ac00f7` |


### Adenda de robustez G03 — 2026-10-24

Diagnóstico opcional en REST y eventos, sin cambios obligatorios para consumidores anteriores. NO_AI y cuota interna mantienen la política explícita. UNKNOWN y agotamiento técnico sin evidencia no generan ALLOW; se conserva PENDING y EXPIRED. Esta adenda sustituye las referencias históricas al ALLOW por agotamiento técnico. Ver [handoff](equipos/moderacion-robustez-handoff.md).

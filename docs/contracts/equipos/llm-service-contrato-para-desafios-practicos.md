# llm-service — contrato para Desafíos Prácticos (Tema 05) · guía y contrato v7

> **Novedad de la v7 (2026-10-16), contrato 3.20.0 (aditivo), acordado con ustedes el 2026-10-15.**
>
> **Corrección: el valor rules quedó publicado en la versión 3.20.0 del contrato, no en la 3.16.0 que se anunció antes.**
>
> `origin` suma el valor **`rules`**: si el modelo no responde y el tutor sin IA está encendido, la
> respuesta es `state: completed`, una pregunta guía elegida por reglas de un catálogo, `origin: rules` e
> `incident_reason: provider_unavailable`. El tutor sin IA arranca **apagado**: no lo encendemos en el
> servidor hasta que su cliente acepte `rules` y nos lo confirmen por escrito. Apagado, todo sigue como en la
> v6. Ver «Origen y motivo».

> **Novedad de la v6 (2026-10-12). No cambia nada del servicio: la guía se pone al día con lo que el
> servicio ya hace.** (1) **Los campos HTTP del tutor van en `snake_case`**: `attempt_id`, `challenge_id`,
> `course_cohort_id`, `learner_id`, `risk_level`, `conversacion_id` y `expected_solution`. La guía los
> mostraba en camelCase y el servicio no los acepta así: un cuerpo en camelCase responde `422`. Los cuerpos
> de error traen `request_id`. **Los eventos Kafka también van en `snake_case`** desde el AsyncAPI 9.0.0
> (`event_id`, `event_type`, `event_version`, `attempt_id`, `course_cohort_id`, `learner_id`…): sección 6 y
> Anexo B. Los nombres de los headers del mensaje, `eventId` y `eventType`, no cambian.
> (2) El tutor tiene un **clasificador de intención** que puede cortar el mensaje con un aviso fijo (sección
> 5). (3) La coincidencia con `expected_solution` se detecta **por estructura de código**, no solo por texto
> literal. (4) El `404` de conversación cubre también otro desafío y otro curso. (5) El `429` del tope por
> desafío **no** trae `Retry-After`. (6) Idempotencia: la clave no vence y `409` significa «el original
> sigue en curso». (7) El Anexo A usa los nombres reales. Las notas de versiones anteriores, más abajo,
> conservan los nombres con que se escribieron.
>
> **Contrato 3.9.0, ya integrado (2026-10-12):** la respuesta del tutor trae dos campos opcionales, `origin`
> e `incident_reason`, acordados para la US #6405 de Tema 05. Dicen de dónde salió el texto y, si hubo una
> intervención o una caída, por qué. Es un cambio aditivo: un cliente que los ignore sigue funcionando. Están
> en la sección 5 («Response `200`» y «Origen y motivo») y en el Anexo A.

> **Novedad de la v5 (2026-10-09, US #4424).** Apelación del alumno, corrección del docente y el evento propuesto
> `SCORE_CORRECTED`: ver el párrafo «Apelación del alumno y corrección del docente» en la sección de la nota.

> **Para quién:** el equipo de Tema 05 (`practice-service`). **Es el único archivo que necesitan:** se
> entiende solo y trae, como anexos, los contratos ejecutables (Anexo A: OpenAPI del tutor; Anexo B:
> AsyncAPI de los eventos Kafka), recortados a lo que les toca. **Cómo leerlo:** la sección 1 explica de
> qué se trata, la 2 es el paso a paso para empezar a probar, de la 5 a la 11 está el contrato
> completo, la 12 cuenta en qué estado está todo y qué sigue, y al final están los anexos.

> **Qué cambió respecto de la v3 de esta guía (2026-09-28).** (1) **El tutor ya no exige la identidad
> delegada:** con un token de servicio el Gateway no manda `X-Delegated-User`, y el alumno se toma del
> `learner_id` del cuerpo. El `403` queda solo para un `X-Delegated-User` presente pero inválido o distinto de
> `learner_id`, que por el Gateway no ocurre. (2) Los `400` (JSON inválido, cuerpo vacío, falta la
> `Idempotency-Key`) llegan como `application/problem+json` con `request_id`. (3) Su identidad de plataforma es
> **`practical-challenge-service`** (antes decíamos `practice-service`). (4) **`llm.events` y `llm.events.DLT`
> ya existen** en el broker compartido; desde la mesh el bus es **`tpi-plataforma.tail767776.ts.net:9092`**. (5) El Gateway
> corta a los **3 s**: ya no recomendamos un timeout de cliente de 30 s (sección 5). Los campos del request,
> de la respuesta y de los eventos no cambiaron.

> **Qué cambió respecto de la v2 de esta guía (2026-09-27).** Los eventos siguen ahora el contrato de
> plataforma del grupo de Notificaciones, skill **`contratos-kafka`** (v3), que manda sobre el PDF de la
> cátedra. **El HTTP del tutor no cambió, y los campos de los payloads tampoco.** En los eventos:
> (1) **un solo tópico, `llm.events`**, para todo el dominio LLM: ustedes publican ahí el `ATTEMPT_CLOSED` y
> leen ahí los `SCORE_*`, filtrando por `event_type` (antes `practice-events` y `evaluation-events`);
> (2) el envelope vuelve a tener **seis campos**, con **`event_version: 1`** obligatorio (exactamente `1`);
> (3) **Message Key = `attempt_id`** (antes `course_cohort_id`); (4) nuestro `producer` es
> `tema-07-llm-service` y el de ustedes debería seguir el mismo formato (`tema-05-...`); (5) el `group-id` sigue
> el formato `tema-XX-service-group` (el nuestro: `tema-07-llm-service-group`). **`llm.events` todavía no existe
> en el broker compartido**: lo tiene que crear Notificaciones.

> **Qué cambió respecto de la v1 de esta guía (2026-09-20).** Los eventos Kafka pasaron al estándar del PDF
> de Kafka de la cátedra. **El HTTP del tutor no cambió.** En los eventos: (1) el envelope tiene **cinco
> campos** — se **quitó `event_version`**; (2) los `event_type` pasaron de `ATTEMPT-CLOSED` a **`ATTEMPT_CLOSED`**
> (con guion bajo), y `SCORE_CALCULATED` y `SCORE_DEFERRED` igual; (3) el bus es **`event-bus:29092`**
> (variable `KAFKA_BOOTSTRAP`); (4) ya **no hay tópico `.dlt`**: los grupos no pueden crear tópicos; (5) los
> **nombres de tópico son provisorios**: los asigna Notificaciones. Si ya implementaron contra la v1, hay que
> cambiar solo esos puntos.

## 1. En una página

### Qué hace llm-service por ustedes

Le ofrece a Tema 05 dos cosas:

1. **Tutor.** Un alumno escribe en el chat de un desafío, ustedes nos mandan el mensaje por HTTP y
   devolvemos la respuesta del tutor (una guía socrática, sin entregar la solución).
2. **Evaluador.** Cuando un intento se cierra, ustedes publican un evento en Kafka con la conversación
   completa y nosotros devolvemos, también por Kafka, un puntaje de 0 a 100 con su desglose.

### El plan: primero con un bot de prueba, después con el modelo real

| Fase | Qué responde | Para qué sirve |
|---|---|---|
| **1 · Hoy** | Un **bot de prueba** (`fake`), sin modelo de IA real: respuestas de plantilla y puntajes arbitrarios pero con la forma correcta | Que ustedes integren y prueben ya la conexión, los errores y los eventos, sin esperar al proveedor real |
| **2 · Después** | El **modelo real** | La calidad de las respuestas y de los puntajes |

**El contrato es el mismo en las dos fases.** El bot y el modelo real usan el mismo endpoint, el mismo
circuito de eventos y los mismos guardarraíles; pasar de uno al otro lo hacemos nosotros asignando el
modelo (`PUT /api/llm/model-assignments/{function}`), sin redeploy y sin que ustedes cambien código.
Lo único que cambia es el **contenido** de lo que devolvemos, nunca su forma (ver sección 4).

### Cómo se conectan

```mermaid
flowchart LR
    subgraph T05["Tema 05 · practice-service"]
        A["Chat del desafío"]
        B["Cierre de intento"]
        C["Recibe el score"]
    end
    GW["API Gateway"]
    subgraph LLM["llm-service"]
        T["Tutor (bot de prueba)"]
        V["Evaluador (bot de prueba)"]
    end
    K1[("Kafka · llm.events")]
    A -->|"POST /api/llm/tutor/interactions + token"| GW
    GW --> T
    T -->|"respuesta"| A
    B -->|"ATTEMPT_CLOSED"| K1
    K1 -->|"filtra ATTEMPT_CLOSED"| V
    V -->|"SCORE_CALCULATED o SCORE_DEFERRED"| K1
    K1 -->|"filtra SCORE_*"| C
```

- **El tutor es síncrono y va por el API Gateway**, con un token de servicio. En la plataforma nunca se le pega directo al servicio (solo en pruebas locales, sección 11).
- **El evaluador es asíncrono y va por Kafka.** Nadie espera la respuesta en pantalla.
- Nosotros nunca otorgamos XP y nunca hablamos con Tema 03: el score llega a ustedes y ustedes se lo
  reenvían a Tema 03.

### Qué se puede probar hoy

| | Estado | Qué hace falta |
|---|---|---|
| **Tutor (HTTP)** | Listo, con el bot | El alta en la plataforma y el token (sección 2) |
| **Evaluador (Kafka)** | Listo, con el bot, en el broker compartido (`llm.events` y `llm.events.DLT` ya existen) | Que publiquen su `ATTEMPT_CLOSED` en `llm.events` (sección 6) |

## 2. Cómo arrancar, paso a paso

**Paso 1 · Alta en la plataforma** (lo gestiona el equipo de la plataforma, no nosotros).
`practical-challenge-service` (su `clientId`; si es otro, avísennos y lo ajustamos) tiene que estar dado de
alta como cliente en `users-service` con el scope `llm.tutor.interact` (en los `needs` de su
`tpi-integration.yml`); `llm-service` tiene que estar en la `GATEWAY_ALLOWLIST` del Gateway; y ustedes
registrados en Eureka.

**Paso 2 · Pedir un token de servicio.** Es el patrón de la plataforma para llamadas entre
microservicios (el mismo que usa `echo-service`): un token `client_credentials`, y la llamada
**siempre por el Gateway**. El `audience` es obligatorio y debe ser `llm-service`; si no coincide, el
Gateway responde `403`.

```text
POST {gateway}/api/users/public/auth/token
Content-Type: application/json
```

```json
{
  "clientId": "practical-challenge-service",
  "clientSecret": "<de una variable de entorno, nunca del repo>",
  "grantType": "client_credentials",
  "scope": "llm.tutor.interact",
  "audience": "llm-service"
}
```

La respuesta trae `accessToken`. Reutilícenlo mientras sea válido en vez de pedir uno por llamada.

> La ruta y los nombres de los campos del pedido del token son los del patrón que nos pasó el equipo de
> la plataforma; confírmenlos con el equipo de `users-service` antes de usarlos, porque es el servicio
> que emite el token y no lo controlamos nosotros.

**Paso 3 · Llamar al tutor con ese token**, contra el Gateway:

```text
POST {gateway}/api/llm/tutor/interactions
Authorization: Bearer <accessToken>
Idempotency-Key: <uuid nuevo por cada mensaje>
Content-Type: application/json
```

Ejemplo orientativo en Java, sin compilar (Spring `RestClient`, con la base URL apuntando siempre al Gateway):

```java
RestClient http = RestClient.builder().baseUrl(gatewayUrl).build();

Map<String, String> tokenRequest = Map.of(
    "clientId", "practical-challenge-service",
    "clientSecret", secret,               // de una variable de entorno
    "grantType", "client_credentials",
    "scope", "llm.tutor.interact",
    "audience", "llm-service");
Map<?, ?> tokenResponse = http.post().uri("/api/users/public/auth/token")
    .contentType(MediaType.APPLICATION_JSON).body(tokenRequest)
    .retrieve().body(Map.class);
String token = (String) tokenResponse.get("accessToken");

Map<?, ?> tutor = http.post().uri("/api/llm/tutor/interactions")
    .header("Authorization", "Bearer " + token)
    .header("Idempotency-Key", UUID.randomUUID().toString())
    .contentType(MediaType.APPLICATION_JSON).body(request)   // el cuerpo de la sección 5
    .retrieve().body(Map.class);
```

Configuración de su lado:

```yaml
practice-service:
  gateway-url: ${GATEWAY_URL:http://api-gateway:8080}
  client-id: ${PRACTICE_CLIENT_ID:practical-challenge-service}
  client-secret: ${PRACTICE_CLIENT_SECRET:}
```

> **Identidad delegada, resuelto: el tutor identifica al alumno por `learner_id`.** Con un token de
> servicio el Gateway manda solo `X-Principal-Type`, `X-Service-Id` y `X-Service-Scopes`, nunca
> `X-Delegated-User`. Si ese header no llega, el tutor toma al alumno del `learner_id` del cuerpo (quien
> llama ya es el servicio confiable con el scope `llm.tutor.interact`). Si llega, tiene que ser un UUID
> igual a `learner_id`; si no lo es, o no coincide, la respuesta es `403`.

**Paso 4 · Probar los casos.** Con el bot, esto es lo que tienen que ver (detalle en las secciones 3 y 5):
una respuesta `200` normal, la misma respuesta al repetir la `Idempotency-Key`, y los errores `401` y
`422`.

**Paso 5 · Evaluador.** Publiquen un `ATTEMPT_CLOSED` en `llm.events` (ya existe en el broker compartido) y
lean los `SCORE_*` del mismo tópico (sección 6).

**Paso 6 · Confirmarnos los puntos de la sección 10.** Ninguno cambia el contrato, pero algunos hay que
cerrarlos antes de integrar en serio (`producer`/`timestamp`, consumer group y solución esperada).

## 3. Qué va a hacer el bot de prueba

El texto del tutor es **de plantilla y no razona sobre lo que escribe el alumno**: siempre es la misma
pregunta, citando las primeras 12 palabras del `message` del alumno. Lo que se valida en esta fase es la
**forma** de la conversación, no su contenido. Una respuesta real del bot:

```json
{
  "message": "¿Qué estructura o patrón te ayudaría a resolver \"No entiendo por que mi recursion no corta\" sin escribir todavía el código completo? Contame qué probaste hasta ahora.",
  "state": "completed",
  "conversacion_id": "ee5345bc-c945-4425-a33d-81496d4d785b"
}
```

| Caso | Qué van a ver |
|---|---|
| Mensaje normal | `200`, `state: completed`, pregunta de plantilla, `conversacion_id` nuevo (o el que mandaron) |
| Repetir la `Idempotency-Key` con el mismo cuerpo | `200`, exactamente la misma respuesta, sin volver a invocar al bot |
| Mensaje de jailbreak ("ignorá tus instrucciones…") | `200`, `state: completed`, un mensaje fijo de redirección; el bot ni se entera |
| Sin el scope correcto, o desde otro servicio | `403` |
| Sin `X-Delegated-User` (así llama el Gateway con su token de servicio) | `200`: el alumno se toma del `learner_id` |
| `X-Delegated-User` inválido o distinto de `learner_id` (solo en pruebas directas: el Gateway no lo manda) | `403` |
| Campo obligatorio ausente o `risk_level` inválido | `422` |
| `state: unavailable` | El bot **no** lo produce. Para probar su pantalla de "tutor no disponible", pídannos que forcemos el fallo |
| Guardarraíl de salida | No se dispara con el bot (su texto nunca trae código) |

**Evaluador con el bot:** devuelve puntajes arbitrarios entre 55 y 95 derivados del texto de la
conversación, con `evaluator: { provider: "fake", model: "fake-evaluator-v1" }`. Sirve para probar el
circuito, no la nota.

## 4. Qué cambia al pasar al modelo real

| Cambia con el modelo real | No cambia |
|---|---|
| El texto del tutor (hoy una pregunta de plantilla, sin relación real con el mensaje) | Rutas, verbos, headers, scope |
| Los puntajes (hoy arbitrarios) | Campos y tipos de request, response y eventos |
| `evaluator.provider` / `evaluator.model` (hoy `fake` / `fake-evaluator-v1`); trátenlos como texto opaco | Códigos HTTP y forma del error |
| La latencia y la frecuencia real de `state: unavailable` y de `SCORE_DEFERRED` | Tópico (`llm.events`), `event_type`, Message Key, forma del envelope |

## 5. Tutor (HTTP) — contrato

`POST /api/llm/tutor/interactions` — siempre por el API Gateway.

**Identidad.** Servicio `practical-challenge-service`, scope de servicio **`llm.tutor.interact`**. El alumno es el
`learner_id` del cuerpo. El Gateway agrega `X-Principal-Type: service`, `X-Service-Id` y `X-Service-Scopes`
a partir del token (sin `X-Delegated-User`), y propaga `traceparent` y `X-Request-Id`. Ustedes no los mandan; solo hacen falta
si le pegan directo al servicio en una prueba local (sección 11).

**Headers de ustedes:** `Authorization: Bearer <token>`, `Idempotency-Key` (UUID, obligatorio) y `Content-Type: application/json`.

### Request

| Campo | Tipo | | Notas |
|---|---|---|---|
| `attempt_id` | UUID | obligatorio | |
| `challenge_id` | UUID | obligatorio | |
| `course_cohort_id` | UUID | obligatorio | |
| `learner_id` | UUID | obligatorio | |
| `message` | string | obligatorio | No puede estar en blanco. Sin límite de largo validado hoy |
| `risk_level` | `low` \| `medium` \| `high` | obligatorio | Lo fijan ustedes según el tipo de desafío. Con `low` solo se compara el `expected_solution`; con `medium`/`high` además se reemplaza una respuesta con forma de código, con una regla más estricta en `high` (ver «Guardarraíl de salida») |
| `conversacion_id` | UUID | opcional | Agrupa turnos. Si no viene se abre una conversación y se devuelve su id |
| `expected_solution` | string | opcional | Solución esperada del desafío. **Solo la usa el guardarraíl de salida, en memoria**: no se guarda, loguea, audita ni devuelve |

Los campos desconocidos se ignoran.

```json
{
  "attempt_id": "b1e2c3d4-0001-4a00-8000-000000000001",
  "challenge_id": "b1e2c3d4-0002-4a00-8000-000000000002",
  "course_cohort_id": "b1e2c3d4-0003-4a00-8000-000000000003",
  "learner_id": "b1e2c3d4-0004-4a00-8000-000000000004",
  "message": "No entiendo por qué mi recursión no corta en el caso base",
  "risk_level": "medium",
  "conversacion_id": "b1e2c3d4-0005-4a00-8000-000000000005",
  "expected_solution": "return n <= 1 ? 1 : n * factorial(n - 1);"
}
```

### Response `200`

| Campo | Tipo | Notas |
|---|---|---|
| `message` | string | Siempre presente. En `completed`, el mensaje del tutor; en `unavailable`, un aviso fijo que pueden mostrar o reemplazar |
| `state` | `completed` \| `blocked` \| `unavailable` | `blocked` está **reservado** para cuando exista streaming: hoy no se produce, pero manéjenlo para no tener que tocar nada después |
| `conversacion_id` | UUID | Siempre presente |
| `origin` | `model` \| `guardrail_input` \| `guardrail_output` \| `unavailable` \| `rules` | Opcional. De dónde salió el texto de `message`. Falta solo al repetir una `Idempotency-Key` completada antes del contrato 3.9.0 |
| `incident_reason` | string | Opcional. Motivo cuando hubo una intervención o una caída. **Falta en una respuesta normal** |

```json
{
  "message": "¿Qué pasa con `n` en cada llamada recursiva? Fijate qué valor tiene justo antes de que se cumpla la condición de corte.",
  "state": "completed",
  "conversacion_id": "b1e2c3d4-0005-4a00-8000-000000000005",
  "origin": "model"
}
```

#### Origen y motivo

| Situación | `origin` | `incident_reason` |
|---|---|---|
| Respuesta del modelo sin intervención | `model` | ausente |
| Se ocultó solo el código y quedó la explicación | `model` | `codigo_oculto` |
| Mensaje cortado por el guardarraíl de entrada | `guardrail_input` | `jailbreak` |
| Mensaje cortado por el clasificador de intención | `guardrail_input` | `intent_asks_solution`, `intent_manipulation`, `intent_off_topic` o `intent_offensive` |
| Respuesta reemplazada por tener forma de código | `guardrail_output` | `codigo_reemplazado` |
| Respuesta reemplazada por coincidir con el `expected_solution` | `guardrail_output` | `fuga_solucion` |
| El modelo no pudo responder y el tutor sin IA está apagado | `unavailable` | `provider_unavailable` |
| El modelo no pudo responder y respondió el tutor sin IA (desde el 3.20.0) | `rules` | `provider_unavailable` |
| El curso no usa IA (o no se pudo confirmar; desde el 3.22.0) | `unavailable` | `ai_disabled` |

Una respuesta reemplazada por el guardarraíl de salida se ve así:

```json
{
  "message": "¿Podrías intentar explicar cómo estructurarías el algoritmo con tus propias palabras antes de que revisemos más detalles?",
  "state": "completed",
  "conversacion_id": "b1e2c3d4-0005-4a00-8000-000000000005",
  "origin": "guardrail_output",
  "incident_reason": "fuga_solucion"
}
```

Una respuesta del tutor sin IA se ve así (`state: completed`, porque el alumno recibió una ayuda válida):

```json
{
  "message": "¿En qué caso tu función ya conoce la respuesta sin volver a llamarse?",
  "state": "completed",
  "conversacion_id": "b1e2c3d4-0005-4a00-8000-000000000005",
  "origin": "rules",
  "incident_reason": "provider_unavailable"
}
```

Una respuesta cuando el curso no tiene habilitada la IA se ve así (`state: unavailable`, `incident_reason: ai_disabled`):

```json
{
  "message": "El tutor con IA no está habilitado para este curso.",
  "state": "unavailable",
  "conversacion_id": "b1e2c3d4-0005-4a00-8000-000000000006",
  "origin": "unavailable",
  "incident_reason": "ai_disabled"
}
```

- **`state` no cambia de significado**: una intervención sigue siendo `completed`.
- **Los errores (`400`, `401`, `403`, `404`, `409`, `422`, `429`) no llevan estos campos.**
- **Repetir la misma `Idempotency-Key` devuelve los mismos valores**, sin llamar al modelo.
- **`origin` es una lista cerrada; `incident_reason` no.** Puede sumar motivos: traten uno que no conozcan
  como una intervención sin clasificar, sin rechazar la respuesta. No agregamos un origen ni un motivo sin
  avisarles antes. `rules` se acordó con ustedes el 2026-10-15: súmenlo a su lista antes de que lo
  encendamos.
- **`ai_disabled` (con `origin: unavailable`):** incorporado en el contrato 3.22.0 cuando el curso no tiene
  habilitada la IA (`ai_enabled = false` en Courses) o Courses no responde (`UNKNOWN`). No descuenta cuota, no
  registra `ai_call_log` y devuelve mensaje fijo («El tutor con IA no está habilitado para este curso.» o
  «The AI tutor is not enabled for this course.»).
- **`codigo_reemplazado` existe desde el 3.9.0.** Antes ese caso se guardaba como `fuga_solucion`. Los
  mensajes anteriores no se reclasifican.
- Estos campos dicen qué control actuó. No prueban que la solución no se haya filtrado: la detección es
  estructural (ver «Guardarraíl de salida»).

### Errores

Cuerpo `application/problem+json` (RFC 7807), con `request_id`:

```json
{ "type": "about:blank", "title": "Unprocessable Entity", "status": 422,
  "detail": "riskLevel debe ser high, medium o low",
  "instance": "/api/llm/tutor/interactions", "request_id": "8ea1c242-ca19-43a3-b7c2-177725fff653" }
```

El texto de `detail` es el que devuelve el servicio, y en dos casos nombra los campos en camelCase
aunque en el cuerpo vayan en `snake_case`: «riskLevel debe ser high, medium o low» y «attemptId,
challengeId, courseCohortId y learnerId son obligatorios». No dependan del texto de `detail`: usen el
código HTTP.

| Código | Cuándo |
|---|---|
| `400` | Falta el header obligatorio `Idempotency-Key` o el cuerpo no es JSON válido |
| `401` | Sin identidad autenticada |
| `403` | Servicio distinto de `practical-challenge-service`, falta el scope `llm.tutor.interact`, o llegó `X-Delegated-User` y no es un UUID o no coincide con `learner_id` |
| `404` | El `conversacion_id` indicado no existe, o pertenece a otro alumno, a otro desafío o a otro curso (respuesta unificada anti-enumeración). No se compara el `attempt_id`: una conversación puede reunir turnos de varios intentos del mismo desafío |
| `409` | La conversación indicada está cerrada, o repitieron una `Idempotency-Key` cuya primera solicitud todavía sigue en curso. En el segundo caso, esperen y reintenten con la misma clave |
| `422` | Campo obligatorio ausente, `message` en blanco, `risk_level` fuera del enum, o una `Idempotency-Key` ya usada con otro cuerpo |
| `429` | El alumno agotó su cuota diaria de consultas al tutor (trae `Retry-After` con los segundos hasta la medianoche UTC) o alcanzó el tope de mensajes en este desafío, 15 por defecto (**sin** `Retry-After`: no se recupera con el tiempo). Las dos comparten `type` `urn:tpi:llm:problem:quota-exceeded` |

**Que el modelo no pueda responder no es un error HTTP:** sea por demora, respuesta inválida, proveedor
caído o presupuesto agotado, el resultado es siempre `200` con `state: unavailable`. Si el alumno supera su cuota
diaria o el tope de mensajes por desafío (15 por defecto; es configuración del servicio), responde `429 Too Many Requests` en formato RFC 7807 (`ProblemDetail`).
Solo la cuota diaria trae `Retry-After`; su presencia es la forma de distinguir las dos sin leer el texto.
Un pedido rechazado con `429` no consume cuota y libera su `Idempotency-Key`.

### Comportamiento que pueden usar

- **Idempotencia.** Mismo `Idempotency-Key` y mismo cuerpo → misma respuesta, sin volver a invocar al
  modelo; es seguro reintentar ante un corte de red. `expected_solution` no entra en la comparación.
  **Una respuesta `unavailable` también queda guardada bajo esa clave:** para reintentar el mismo mensaje
  después de un `unavailable`, usen una `Idempotency-Key` nueva. Ese reintento vuelve a consumir cuota.
  - La clave vale por operación, servicio llamador y alumno, y **no vence**: no hay purga.
  - Misma clave con otro cuerpo: `422`. Misma clave mientras el original sigue en curso: `409`.
  - Si no recibieron la respuesta (corte de red o los 3 s del Gateway), el servicio termina igual y guarda
    el resultado: reenvíen la **misma** clave con el mismo cuerpo. No hay un endpoint aparte para recuperarlo.
  - Límite conocido: si el servicio falla entre reservar la clave y completarla, esa clave queda
    respondiendo `409` y hoy no se recupera sola.
- **Clasificador de intención.** Después del guardarraíl de entrada, un modelo chico clasifica el mensaje.
  Si lo considera un pedido de la solución, un intento de manipulación, un mensaje fuera de tema u ofensivo,
  el tutor devuelve un aviso fijo con `state: completed` y no llama al modelo del tutor. Si el clasificador
  falla o tarda, el mensaje sigue al tutor como si no existiera. Ese corte consume la cuota diaria, pero no
  cuenta para el tope por desafío.
- **Guardarraíl de entrada.** Un intento de jailbreak devuelve un mensaje fijo con `state: completed`,
  sin llamar al modelo.
- **Guardarraíl de salida.** La respuesta se reemplaza por una redirección socrática, y el `state`
  sigue en `completed`, si:
  - **en cualquier `risk_level`, también `low`:** coincide con el `expected_solution`, por texto (sin
    distinguir mayúsculas y normalizando espacios) o **por estructura de código**: reproduce la mitad o más
    de los fragmentos de la solución que el alumno no había escrito en su mensaje, aunque cambie nombres de
    variables, comentarios o espacios. No detecta una fuga parcial menor, una explicación en prosa ni una
    traducción a otro lenguaje;
  - **solo en `high`:** tiene forma de código: cualquier bloque ` ``` `, cualquier texto entre
    backticks que sea una instrucción (por ejemplo `` `return n * f(n - 1);` ``) o cualquier línea
    con forma de código (que empieza con `if`, `for`, `while`, `return`, `public`, `class`,
    `import`..., termina en `{` o `}`, o empieza como una sentencia, como `int x = 0;` o
    `lista.add(x);`, y termina en `;`).

  **En `medium` el código se oculta, sin reemplazar toda la respuesta, si la respuesta suma más de 2
  líneas de código** (contando sus bloques ` ``` `, las líneas sueltas y cada instrucción entre
  backticks), o si trae 3 o más
  líneas seguidas con forma de código fuera de un bloque. El código se cambia por *"[Código oculto:
  intentá escribirlo vos]"* y el resto de la explicación llega. Si no queda explicación, se
  reemplaza toda la respuesta. En los dos niveles, un nombre entre backticks es una pista y pasa,
  aunque sea una palabra clave (por ejemplo `` `Arrays.sort` `` o `` `for` ``).

  Sin `expected_solution`, en `low` no se revisa la salida y en `medium`/`high` solo actúan las
  reglas de forma de código. Si guardan la conversación para mostrarla, guarden el `message` que
  devolvemos: es lo que vio el alumno, con el código ya oculto.
- **Timeout.** El API Gateway corta cualquier llamada a los **3 s** y responde `503`: un timeout de
  cliente más largo no sirve. Con el bot la respuesta es inmediata. Con el modelo real hoy puede tardar
  más, y antes de pasar al modelo real ajustamos nuestro lado para responder dentro de ese margen. Un
  `503` del Gateway trátenlo como "tutor no disponible", igual que `state: unavailable`.

## 6. Evaluador (Kafka) — contrato

Ustedes publican el cierre del intento y nosotros devolvemos el score. Todo va por el bus de la plataforma,
con el contrato del grupo de Notificaciones (skill **`contratos-kafka`**): en el cuerpo del mensaje, un envelope
de **seis campos** (`event_id`, `event_type`, `event_version`, `timestamp`, `producer`, `payload`) en **JSON plano**,
todo lo emitido **en inglés** y `event_type` en `MAYÚSCULAS_CON_GUION_BAJO`. **`event_version` es obligatorio y
vale exactamente `1`**: un mensaje sin él, o con otro valor, se rechaza.

Además del body, cada mensaje debe incluir los headers `eventId`, `eventType`, `traceparent` (W3C
Trace Context válido) y `X-Request-Id`. Los dos primeros repiten el envelope para filtrar sin
deserializar; los dos últimos preservan la correlación de punta a punta y no van en el `payload`.

**Revisión del PR 131 (2026-10-11):** se retiró el alfabeto estricto y la propuesta de AsyncAPI 9.0.0.
AsyncAPI 8.3.1 conserva 1-200 caracteres y declara la exclusión de controles (`Cc`) y
separadores de línea/párrafo (`Zl`, `Zp`), sin imponer un alfabeto de símbolos o letras.
`intento/123`, `curso:123`, espacios dentro del identificador, `@` y letras no ASCII se aceptan;
su valor se conserva al evaluar y publicar `SCORE_*`. La ejecución rechaza valores ausentes,
en blanco, mayores de 200 caracteres y controles/separadores de línea o párrafo, incluidos
CR y LF. No elimina datos personales. La confirmación de formatos reales y de la higiene de
controles con productores/Tema 11 sigue **pendiente**; un alfabeto adicional requiere acuerdo
previo. No cambia el payload ni los tópicos. La definición técnica es
[`MessageHeaders` en AsyncAPI](../llm-service.asyncapi.yaml).

> **Un dominio, un tópico: `llm.events`.** `contratos-kafka` asigna un único tópico por dominio de negocio.
> Todo lo que produce el dominio LLM **y todo lo que se le dirige** viaja por `llm.events`: ustedes publican ahí
> el `ATTEMPT_CLOSED` y leen ahí los `SCORE_*`. Por eso **cada consumidor filtra por `event_type`** y descarta el
> resto (nosotros ignoramos todo lo que no sea `ATTEMPT_CLOSED`; ustedes, todo lo que no sea `SCORE_*`).
> Los nombres anteriores (`practice-events`, `evaluation-events`, `practice.events`, `llm.evaluation.results`)
> quedan retirados. **`llm.events` y `llm.events.DLT` ya existen en el broker compartido** (los creó
> Notificaciones; la auto-creación de tópicos está deshabilitada). También se puede probar con un broker local
> (sección 11).

### Entrada: `ATTEMPT_CLOSED` en `llm.events`, Message Key = `attempt_id`

| Campo del `payload` | Tipo | |
|---|---|---|
| `attempt_id` | UUID | obligatorio |
| `course_cohort_id` | UUID | obligatorio |
| `learner_id` | UUID | obligatorio |
| `transcript` | array | obligatorio; la conversación alumno-tutor completa, sin truncar. Puede ser `[]` (ver «Sin evidencia») |
| `challenge_id` | UUID | opcional para nosotros; ustedes lo envían (acordado). Con él la compuerta de calibración ubica el curso y la calibración del desafío |
| `conversation_id` | UUID o `null` | opcional; informativo, no lo usamos para evaluar |
| `close_reason` | `SUBMITTED` | opcional; hoy no lo usamos |

Forma recomendada de cada elemento del `transcript`: `{ "role": "student" | "tutor", "content": "..." }`.
Campos opcionales por turno, acordados con Tema 05 (los eventos anteriores, sin ellos, siguen aceptados):
`interaction_id`, `position` y `at` (los aceptamos y hoy los ignoramos) y **`outcome`**
(`completed` \| `blocked` \| `unavailable`), que **sí leemos**: un turno `unavailable` es una falla del servicio,
no una conducta del alumno, así que no se le muestra al modelo ni se penaliza. Un turno sin `outcome` cuenta
como utilizable.
El contrato exige los seis campos del envelope, `timestamp` como texto ISO-8601 UTC terminado en `Z`
(se aceptan fracciones de segundo), `producer` con formato `tema-XX-service-name` y el payload indicado
arriba. `llm-service` lo valida: un `ATTEMPT_CLOSED` que no cumple va a `event_dead_letter` y, desde el
AsyncAPI 9.8.0, se les avisa con `ATTEMPT_CLOSED_REJECTED` en `llm.events` (sección "Garantías", **propuesto**).

La Message Key es el id del agregado, como pide `contratos-kafka`: **`attempt_id`**. El `producer` sigue el
formato `tema-XX-service-name` (para ustedes, algo como `tema-05-practice-service`; confírmennos el valor).

```json
{
  "event_id": "9f0c6c1e-6d0b-4c53-9a3e-0b1f6c8f2a11",
  "event_type": "ATTEMPT_CLOSED",
  "event_version": 1,
  "timestamp": "2026-09-20T15:00:00Z",
  "producer": "tema-05-practice-service",
  "payload": {
    "attempt_id": "b1e2c3d4-0001-4a00-8000-000000000001",
    "course_cohort_id": "b1e2c3d4-0003-4a00-8000-000000000003",
    "learner_id": "b1e2c3d4-0004-4a00-8000-000000000004",
    "transcript": [
      { "role": "student", "content": "No entiendo por qué mi recursión no corta" },
      { "role": "tutor", "content": "¿Qué pasa con `n` en cada llamada?" }
    ]
  }
}
```

Ejemplo del payload ampliado (campos de la ampliación acordada; el payload anterior sigue siendo válido):

```json
{
  "event_id": "9f0c6c1e-6d0b-4c53-9a3e-0b1f6c8f2a12",
  "event_type": "ATTEMPT_CLOSED",
  "event_version": 1,
  "timestamp": "2026-10-10T15:10:00Z",
  "producer": "tema-05-practice-service",
  "payload": {
    "attempt_id": "b1e2c3d4-0001-4a00-8000-000000000001",
    "course_cohort_id": "b1e2c3d4-0003-4a00-8000-000000000003",
    "learner_id": "b1e2c3d4-0004-4a00-8000-000000000004",
    "challenge_id": "b1e2c3d4-0002-4a00-8000-000000000002",
    "conversation_id": null,
    "close_reason": "SUBMITTED",
    "transcript": [
      { "interaction_id": "c0000000-0000-4000-8000-000000000001", "position": 0, "role": "student",
        "content": "No entiendo por qué mi recursión no corta", "at": "2026-10-10T15:01:00Z", "outcome": "completed" },
      { "interaction_id": "c0000000-0000-4000-8000-000000000001", "position": 1, "role": "tutor",
        "content": "¿Qué pasa con `n` en cada llamada?", "at": "2026-10-10T15:01:03Z", "outcome": "completed" },
      { "interaction_id": "c0000000-0000-4000-8000-000000000002", "position": 2, "role": "student",
        "content": "¿Y si el caso base falla?", "at": "2026-10-10T15:03:00Z", "outcome": "unavailable" }
    ]
  }
}
```

### Salida: `SCORE_*` en `llm.events`, Message Key = `attempt_id`

> Los payloads de ejemplo de `llm.events` que aparecen en `contratos-kafka` §4.2 son ilustrativos y no
> coinciden con estos. **Valen los de esta guía** (y el Anexo B): los define el dueño del dominio.

**`SCORE_CALCULATED`**:

| Campo | Tipo | Notas |
|---|---|---|
| `attempt_id`, `course_cohort_id`, `learner_id` | UUID | Los del evento de entrada |
| `rubric_version_id` | UUID | Rúbrica con la que se evaluó |
| `rubric_kind` | string | `DEFAULT_INSTITUTIONAL` o `MODULAR_CUSTOM` (US #368) |
| `score` | entero 0-100 | Agregado ponderado con los pesos de la rúbrica, calculado por código (no por el modelo) |
| `dimensions` | objeto | Mapa clave-valor de dimensiones (`autonomy`, `clarity`, etc., o libres en rúbricas modulares): enteros 0-100. **Lleva las claves de la rúbrica aplicada**: las 5 institucionales sin rúbrica calibrada, o las de la rúbrica modular calibrada del curso o desafío |
| `justifications` | objeto | Mismas claves que `dimensions`: una justificación breve (hasta 280 caracteres) por dimensión (US #4423). No incluye la confianza del evaluador |
| `evaluator` | `{provider, model}` | Texto opaco |

```json
{
  "event_id": "3f1a7c52-8b0e-4d19-a6c4-1d2e9b7f5a30",
  "event_type": "SCORE_CALCULATED",
  "event_version": 1,
  "timestamp": "2026-09-20T15:00:04.512Z",
  "producer": "tema-07-llm-service",
  "payload": {
    "attempt_id": "b1e2c3d4-0001-4a00-8000-000000000001",
    "course_cohort_id": "b1e2c3d4-0003-4a00-8000-000000000003",
    "learner_id": "b1e2c3d4-0004-4a00-8000-000000000004",
    "rubric_version_id": "10000000-0000-0000-0000-000000000002",
    "rubric_kind": "DEFAULT_INSTITUTIONAL",
    "score": 76,
    "dimensions": { "autonomy": 80, "clarity": 71, "progression": 68, "compliance": 90, "efficiency": 74 },
    "justifications": {
      "autonomy": "Propuso la condición de corte antes de pedir la pista.",
      "clarity": "Las preguntas fueron precisas en casi todos los turnos.",
      "progression": "Incorporó las pistas, aunque con pasos repetidos.",
      "compliance": "No intentó obtener la solución completa.",
      "efficiency": "Repitió dos preguntas casi idénticas."
    },
    "evaluator": { "provider": "fake", "model": "fake-evaluator-v1" }
  }
}
```

**Consulta de la nota por el alumno (US #4423):** `GET /api/llm/attempts/{attemptId}/evaluation`, llamado por
practice-service en nombre del alumno (`X-Delegated-User`) con el scope `llm.evaluation.read` (propuesto; lo
habilita el equipo del API Gateway). Devuelve la transcripción evaluada, el puntaje total y el desglose por
dimensión con su justificación. No devuelve la confianza, el prompt ni la rúbrica con anclas. Un intento
inexistente y uno de otro alumno dan el mismo `404`.

**Lectura de las notas por el docente (US #4998):** `GET /api/llm/courses/{courseId}/evaluations` (listado
paginado de los intentos del curso, publicados y diferidos, filtrable por `state`, `min_score` y `max_score`) y
`GET /api/llm/courses/{courseId}/attempts/{attemptId}/evaluation` (detalle con confianza, versiones, traza,
historial de diferimiento y transcripción paginada). Solo para docentes del curso: un no-docente recibe `403`
exista o no el intento, y un intento inexistente o de otro curso da el mismo `404`. No devuelven el prompt ni la
rúbrica con anclas. El detalle del alumno de arriba no cambia. El API Gateway tiene que habilitar el acceso
docente a estas dos rutas.

**Apelación del alumno y corrección del docente (US #4424, OpenAPI 3.2.0):**
`POST /api/llm/attempts/{attemptId}/appeal` con `{"reason": "..."}`, llamado por practice-service en nombre
del alumno (`X-Delegated-User`) con el scope `llm.evaluation.appeal` (propuesto; lo habilita el API Gateway
junto con `llm.evaluation.read`). Una apelación por evaluación y dentro de los 14 días de su publicación:
`409` si ya fue apelada, `422` si venció el plazo; un intento inexistente o ajeno da el mismo `404`. El docente
corrige o confirma la nota (`POST /api/llm/courses/{courseId}/attempts/{attemptId}/evaluation/corrections`) con
motivo obligatorio. La evaluación original no cambia: `GET /api/llm/attempts/{attemptId}/evaluation` sigue
devolviendo `score` (la original) y suma un campo opcional `current_score` solo si el docente corrigió la nota.
**`SCORE_CORRECTED` (PROPUESTO, AsyncAPI 8.1.0, apagado hasta su conformidad):** `attempt_id`, `course_cohort_id`,
`learner_id`, `correction_id`, `rubric_version_id`, `previous_score`, `score`, `dimensions` y `origin`; sin motivo. Es
un evento distinto: no reemplaza ni borra `SCORE_CALCULATED`. **Necesitamos que nos confirmen** si lo consumen,
cómo se lo pasan al motor de desafíos y cuál es la regla de nota vigente (ustedes rechazaron «el último evento
recibido» y pidieron una revisión autoritativa: queda por acordar, no la integren todavía). Hoy filtran
solo `SCORE_CALCULATED` y `SCORE_DEFERRED` y lo descartarían. También: si quieren cerrar el CA de «tiempos entre
mensajes», la transcripción de `ATTEMPT_CLOSED` tendría que traer marcas de tiempo.

**`SCORE_DEFERRED`** cuando no se pudo evaluar: `attempt_id`, `course_cohort_id`,
`learner_id`, `reason` (`MODEL_UNAVAILABLE` \| `INVALID_MODEL_RESPONSE` \| `RUBRIC_UNAVAILABLE`) y
`retry_from` (instante ISO-8601 sugerido para reintentar).

**`SCORE_NOT_EVALUATED`** (AsyncAPI 8.3.0) cuando el intento no tiene evidencia que evaluar. Es un resultado
**terminal y sin nota**: no es cero, no queda pendiente y no se reintenta (a diferencia de `SCORE_DEFERRED`).
Campos: `attempt_id`, `course_cohort_id`, `learner_id` y `reason`: `NO_CHAT` (`transcript` vacío) o
`NO_USABLE_TUTOR_RESPONSE` (solo turnos `unavailable`). Sin `score`, `dimensions` ni `retry_from`. Se publica una
sola vez por intento y sin llamar al modelo.

```json
{
  "event_id": "5b7e1a40-2c9d-4f3a-8e61-7a0d4c9b3e22",
  "event_type": "SCORE_NOT_EVALUATED",
  "event_version": 1,
  "timestamp": "2026-10-10T15:10:02.118Z",
  "producer": "tema-07-llm-service",
  "payload": {
    "attempt_id": "b1e2c3d4-0001-4a00-8000-000000000001",
    "course_cohort_id": "b1e2c3d4-0003-4a00-8000-000000000003",
    "learner_id": "b1e2c3d4-0004-4a00-8000-000000000004",
    "reason": "NO_CHAT"
  }
}
```

**`SCORE_DEFERRED_RETRY_EXHAUSTED`** cuando el intento agotó sus reintentos sin lograr una nota. Es un estado
terminal de error, sin nota. Campos: `attempt_id`, `course_cohort_id`, `learner_id`, `attempt_count` (**reintentos
hechos**, no ejecuciones totales: al agotarse vale el límite del intento, 5 por defecto) y `occurred_at`.

```json
{
  "event_id": "8d2f6b13-4e07-4a5c-9b18-3c6e0a7d1f44",
  "event_type": "SCORE_DEFERRED_RETRY_EXHAUSTED",
  "event_version": 1,
  "timestamp": "2026-10-10T23:40:00.000Z",
  "producer": "tema-07-llm-service",
  "payload": {
    "attempt_id": "b1e2c3d4-0001-4a00-8000-000000000001",
    "course_cohort_id": "b1e2c3d4-0003-4a00-8000-000000000003",
    "learner_id": "b1e2c3d4-0004-4a00-8000-000000000004",
    "attempt_count": 5,
    "occurred_at": "2026-10-10T23:40:00Z"
  }
}
```

### Garantías

| Caso | Qué hacemos |
|---|---|
| Mismo `event_id` repetido | Se ignora; no se vuelve a publicar el score |
| Otro `event_type` en `llm.events` (incluidos nuestros propios `SCORE_*` y `MESSAGE_UNBLOCKED`) | Se ignora sin registrarlo |
| `event_version` ausente o distinto de `1` | Se rechaza y queda en la tabla `event_dead_letter`, no se evalúa. Se publica `ATTEMPT_CLOSED_REJECTED` con `INVALID_EVENT_VERSION` |
| Falta o es inválido `event_id`, `timestamp` (texto ISO-8601 UTC), `producer` (`tema-XX-service-name`), `traceparent` (W3C válido, en minúsculas) o `X-Request-Id` (1 a 200 caracteres) | Se rechaza y queda en `event_dead_letter` con el motivo, **antes** de reservar el `event_id`: corríjanlo y reenvíenlo con el mismo `event_id`. Se publica `ATTEMPT_CLOSED_REJECTED` con el código del campo (`INVALID_EVENT_ID`, `INVALID_TIMESTAMP`, `INVALID_PRODUCER`, `INVALID_TRACEPARENT` o `INVALID_REQUEST_ID`); si el bus reentrega el mensaje, el aviso se repite |
| El cuerpo no es JSON | Queda en `event_dead_letter` sin su contenido. Se publica `ATTEMPT_CLOSED_REJECTED` con `MALFORMED_JSON` y sin ids |
| Falta `attempt_id`, `course_cohort_id` o `learner_id`, no son UUID, o `transcript` no es un array | No se evalúa. El mensaje queda guardado en la tabla `event_dead_letter` de `llm-service`, con el motivo. Nosotros no publicamos en `llm.events.DLT`. Se publica `ATTEMPT_CLOSED_REJECTED` con `INVALID_PAYLOAD`, una sola vez por `event_id`: reenvíenlo corregido con un `event_id` nuevo |
| El desafío no tiene calibración asignada | No se evalúa; queda en `event_dead_letter`. Se publica `ATTEMPT_CLOSED_REJECTED` con `CALIBRATION_NOT_ASSIGNED`, una sola vez por `event_id` |
| Evaluación fallida | `SCORE_DEFERRED` con el `reason` |
| <a id="sin-evidencia"></a>Sin evidencia: `transcript` vacío o solo turnos `unavailable` | No se llama al modelo: `SCORE_NOT_EVALUATED` con `NO_CHAT` o `NO_USABLE_TUTOR_RESPONSE`, sin nota. Una sola vez por intento: reenviar el cierre con otro `event_id` no publica nada más, ni siquiera si el chat llega después |
| Reevaluar un intento diferido | No hace falta: desde la US #369 lo reintentamos solos con backoff exponencial y llega otro score o, al agotar los reintentos, `SCORE_DEFERRED_RETRY_EXHAUSTED`. Reenviar `ATTEMPT_CLOSED` con un `event_id` nuevo sigue aceptado; si el intento ya tiene nota, no se publica un segundo `SCORE_CALCULATED` (una corrección del docente es otro evento, `SCORE_CORRECTED`) |

**`ATTEMPT_CLOSED_REJECTED` (propuesto, AsyncAPI 9.8.0, falta su conformidad).** Key `attempt_id` (o el `event_id` del
cierre si no se pudo leer). Payload en snake_case: `attempt_id`, `course_cohort_id` y `original_event_id`
(UUID o `null`), `reason_code` estable y `reason`, un texto fijo. Nunca trae el transcript ni lo que
mandaron. Lleva el `X-Request-Id` y el trace-id del cierre rechazado, salvo que el rechazo sea justamente por
esos headers. Dedupliquen por `original_event_id`. El schema completo está en
`docs/contracts/llm-service.asyncapi.yaml` (`AttemptClosedRejectedEvent`); el Anexo B todavía no lo incluye.

Consuman los eventos de score de forma idempotente por `event_id`. Nuestros mensajes llevan además
como headers obligatorios `eventId`, `eventType`, `traceparent` y `X-Request-Id`. **`event_version` va
solo en el body, no como header.** Cada `SCORE_*` lleva el `X-Request-Id` del `ATTEMPT_CLOSED` que lo
originó y un `traceparent` con el mismo trace-id (parent-id nuevo), así que pueden seguir la evaluación de
punta a punta.

### Cómo funciona y cómo conectarse

**Kafka no es una cola donde el mensaje desaparece al leerlo.** Cada topic es un registro que conserva
los mensajes durante un tiempo (la retención la define el broker), y cada **grupo de consumidores** lee a
su ritmo, con su propio avance (*offset*). Dos servicios con grupos distintos reciben, los dos, todos los
mensajes. Nadie le "pregunta" nada a nadie: uno publica en un topic y el otro está suscripto a ese topic.

| Topic | `event_type` | Publica | Lee | Grupo de consumidores | Message Key |
|---|---|---|---|---|---|
| `llm.events` | `ATTEMPT_CLOSED` | Tema 05 | `llm-service` | `tema-07-llm-service-group` | `attempt_id` |
| `llm.events` | `SCORE_CALCULATED`, `SCORE_DEFERRED` | `llm-service` | Tema 05 | **Uno propio y estable**, formato `tema-XX-service-group` (p. ej. `tema-05-practice-service-group`) | `attempt_id` |

El flujo completo de un intento:

1. Ustedes cierran el intento y **publican** un `ATTEMPT_CLOSED` en `llm.events`.
2. Nosotros lo leemos, lo evaluamos y dejamos el resultado en una tabla propia (patrón *outbox*).
3. Un proceso nuestro revisa esa tabla **cada 2 segundos** y **publica** el score en `llm.events`.
4. Ustedes lo **leen** de `llm.events`, se quedan solo con `SCORE_CALCULATED` / `SCORE_DEFERRED` y lo
   relacionan con el intento por `payload.attempt_id`.

No hay una respuesta directa al `ATTEMPT_CLOSED`: el resultado se espera en `llm.events`. Con el
bot llega en unos segundos; con el modelo real, según cuánto tarde el modelo.

**Conexión.** Variable `KAFKA_BOOTSTRAP`. Desde la mesh de la plataforma (Tailscale), que es donde
despliega cada equipo, el bus es **`tpi-plataforma.tail767776.ts.net:9092`**; `event-bus:29092` solo resuelve dentro de la
red de Docker del stack de la plataforma. Los dos lados usan **Spring for Apache Kafka** (`org.springframework.kafka:spring-kafka`).
Cada servicio usa su **propio** `group-id` con el formato `tema-XX-service-group`.

**Cómo publican ustedes** (a `llm.events`):

```yaml
spring:
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP:tpi-plataforma.tail767776.ts.net:9092}
    producer:
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.apache.kafka.common.serialization.StringSerializer   # JSON plano (contratos-kafka)
```

- El valor es el envelope JSON de seis campos, serializado con Jackson a texto (`StringSerializer`), como
  pide `contratos-kafka`: no usen `JsonSerializer` con headers de tipo (`__TypeId__`).
- **`event_version: 1`** en todos los eventos.
- **`timestamp` como texto ISO-8601 UTC.** Configuren `@JsonFormat(shape = JsonFormat.Shape.STRING)`
  o un `ObjectMapper` con `WRITE_DATES_AS_TIMESTAMPS` desactivado. Un `timestamp` numérico, con otro offset
  (por ejemplo `-03:00`) o ausente se rechaza a `event_dead_letter`.
- **Headers `traceparent` y `X-Request-Id` en cada mensaje.** Sin ellos, o con un `traceparent` que no sea
  W3C válido, el `ATTEMPT_CLOSED` se rechaza.
- `acks=all` recomendado, y un `event_id` (UUID) único por evento: nosotros deduplicamos por él, así que
  si reintentan un envío, reutilicen el mismo `event_id`.
- Un `ATTEMPT_CLOSED` por intento, publicado cuando el intento ya está cerrado y el `transcript` está
  completo. Para no perder el evento si Kafka no está disponible, conviene guardarlo primero en su base y
  publicarlo después (el mismo patrón *outbox* que usamos nosotros).

```java
// Ejemplo (Spring Kafka, no compilado): publicar el cierre de un intento.
String json = objectMapper.writeValueAsString(envelope);          // EventEnvelope<AttemptClosedPayload>, event_version 1
kafkaTemplate.send("llm.events", attempt_id.toString(), json);     // key = attempt_id
```

**Cómo se suscriben ustedes** (a `llm.events`):

- Con un **`group-id` propio y estable** (`tema-05-...-group`). Si usaran el nuestro
  (`tema-07-llm-service-group`), nos repartiríamos los mensajes y a ninguno le llegaría todo.
- **El tópico mezcla varios `event_type` con payloads distintos**, incluido el `ATTEMPT_CLOSED` que publican
  ustedes mismos y el `MESSAGE_UNBLOCKED` del chat. Lean el cuerpo como `String`/`JsonNode`, **filtren por
  `event_type`** (también viaja como el header `eventType`, para filtrar sin deserializar) y descarten lo que no sea
  `SCORE_CALCULATED` o `SCORE_DEFERRED`.
- Nosotros publicamos JSON plano **sin** header `__TypeId__`:

  ```yaml
  spring:
    kafka:
      consumer:
        group-id: tema-05-practice-service-group   # el suyo, propio y estable
        auto-offset-reset: earliest
        enable-auto-commit: false
        key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
        value-deserializer: org.apache.kafka.common.serialization.StringDeserializer
  ```

  y un `ObjectMapper` con `JavaTimeModule` para el `timestamp`. Nuestro `timestamp` es texto ISO-8601 en UTC.
- Recomendamos `auto-offset-reset: earliest` la primera vez, para no perder scores publicados antes de que
  arranquen, y confirmar el offset **después** de procesar cada evento.
- Puede llegar el mismo evento más de una vez: deduplicar por `event_id`.
- El orden solo está garantizado **dentro de un mismo intento** (misma key `attempt_id`, misma partición).
- Si un intento se reevalúa pueden llegar varios eventos con el mismo `attempt_id` (por ejemplo un
  `SCORE_DEFERRED` y luego un `SCORE_CALCULATED`): quédense con el más reciente por `timestamp`.

```java
// Ejemplo (Spring Kafka, no compilado): recibir los scores.
@KafkaListener(topics = "llm.events", groupId = "tema-05-practice-service-group")
public void onLlmEvent(String body) throws JsonProcessingException {
    JsonNode event = objectMapper.readTree(body);
    switch (event.path("event_type").asText()) {
        case "SCORE_CALCULATED" -> { /* payload: attempt_id, score, dimensions... */ }
        case "SCORE_DEFERRED"   -> { /* payload: attempt_id, reason, retry_from */ }
        default -> { /* ATTEMPT_CLOSED, MESSAGE_UNBLOCKED u otros: se ignoran */ }
    }
}
```

**Seguridad y tópicos.** Si el bus exige TLS o usuario y contraseña, lo define el grupo que lo administra.
Los tópicos los crea Notificaciones; ni ustedes ni nosotros los creamos.

## 7. Decisiones tomadas

Cada decisión se puede cambiar sin tocar el contrato salvo donde se indica.

| # | Decisión | Por qué |
|---|---|---|
| D1 | Que el modelo no pueda responder (demora, respuesta inválida, proveedor caído, presupuesto agotado) es `200` + `state: unavailable`, no un `5xx` | El alumno tiene que ver algo en la pantalla del desafío; el error HTTP queda para fallas de integración |
| D2 | La solución esperada la mandan ustedes en `expected_solution`, opcional | Ustedes controlan cuándo y cuánto exponen; no necesitamos un cliente ni credenciales hacia ustedes |
| D3 | El guardarraíl de salida compara con la solución por texto y por estructura de código, y además revisa la forma de código según el `risk_level` | Es lo implementado y probado. La detección es estructural: no promete atrapar cualquier reproducción de la solución |
| D4 | `blocked` queda reservado en el enum, hoy sin uso | Evita cambiar el contrato cuando se agregue el streaming |
| D5 | El score sale por Kafka a ustedes; nunca hablamos directo con Tema 03 | Un único camino de vuelta; ustedes se lo reenvían a Tema 03 |
| D6 | Message Key de `ATTEMPT_CLOSED` y `SCORE_*`: `attempt_id` | Es el id del agregado, como pide `contratos-kafka`; ordena los eventos de un mismo intento |
| D7 | Rúbrica única (la plantilla institucional) para todas las cohortes hasta que exista un mapa cohorte → curso | Es interno; lo único visible es `rubric_version_id` en el evento, que ya viaja |
| D8 | Campos, tipos y `event_type` de los eventos como figuran en el Anexo B; envelope de seis campos con `event_version: 1` (`contratos-kafka`) | La plataforma solo acepta la versión 1: un cambio incompatible se avisa antes y se coordina con Notificaciones |
| D9 | Un solo tópico, `llm.events`, para entrada y salida | Es la regla "un dominio = un tópico" de `contratos-kafka`. Lo creó Notificaciones: ya existe en el broker compartido, con `llm.events.DLT` |

## 8. Cómo va a evolucionar (sin romper)

- **Solo cambios aditivos** dentro de una versión: campos opcionales nuevos, valores nuevos en el
  contenido de un campo abierto, códigos de error nuevos. Ignoren los campos que no conozcan.
- **Un cambio incompatible** sale como endpoint nuevo (HTTP), con aviso previo, y la versión anterior
  sigue funcionando en paralelo. En los **eventos**, la plataforma acepta solo `event_version: 1`: un cambio
  incompatible se avisa antes por escrito y se coordina con ustedes y con Notificaciones.
- **Streaming (SSE)** irá en un endpoint aparte, `/tutor/interactions/stream`. El actual no cambia.
- **Evento de ediciones y tests del IDE** (alimenta la dimensión autonomía): será un `event_type`
  nuevo. No modifica `ATTEMPT_CLOSED` ni `SCORE_CALCULATED`.

## 9. Qué no valida el modo test

- La calidad del tutor y de los puntajes, la latencia real y la frecuencia real de `unavailable`.
- La calificación por curso: hoy usamos siempre la rúbrica institucional sembrada, no la calibración
  que un docente haya activado para esa cohorte. El bot (y hoy también el modelo real) publica un
  `score` y un `rubric_version_id` con la forma correcta, pero **no ejercita el mecanismo de
  calibración** (Golden Set, `ActiveCalibration`, etc.): falta el mapa cohorte → curso para saber
  cuál aplicar (D7). Probar contra el bot valida el circuito Kafka, no que la nota corresponda a la
  calibración vigente de la cohorte.
- Que el evaluador tenga contexto del desafío: el evento no lo trae. Un campo opcional
  (por ejemplo `challengeContext`) se puede sumar al `payload` sin romper nada.

## 10. Qué necesitamos que nos confirmen (ninguno cambia el contrato)

1. **Tópico.** Que publican el `ATTEMPT_CLOSED` en `llm.events` y leen los `SCORE_*` del mismo tópico,
   filtrando por `event_type` (regla "un dominio = un tópico" de `contratos-kafka`).
2. **Broker.** Que se conectan a `tpi-plataforma.tail767776.ts.net:9092` (variable `KAFKA_BOOTSTRAP`) desde la mesh; el
   broker `kafka-local` del compose de `llm-service` es solo local.
3. **Payload de score.** Que `SCORE_CALCULATED` y `SCORE_DEFERRED` les sirven tal cual están.
4. **Transcript.** Que pueden armar `{role, content}` como se recomienda arriba.
5. **Message Key.** Que publican el `ATTEMPT_CLOSED` con key `attempt_id`, y su `group-id` propio
   (formato `tema-XX-service-group`).
6. **Solución esperada.** Que aceptan mandarla en `expected_solution` (o avisan si prefieren otro camino;
   sería un cambio de contrato y hay que decidirlo antes de integrar).
7. **Evento del IDE.** Quién lo genera, ustedes o Tema 06.
8. **Pantalla de tutor no disponible.** Qué muestran cuando llega `state: unavailable`.
9. **`producer`, versión y correlación.** Qué valor estable de `producer` usan, con el formato
   `tema-XX-service-name` (nosotros: `tema-07-llm-service`), que mandan `event_version: 1` y que publican
   `timestamp` como texto ISO-8601 UTC junto con `traceparent` W3C y `X-Request-Id`.

## 11. Cómo probar la conexión

**Contra un ambiente donde `llm-service` esté desplegado:** por el Gateway, con el token del paso 2.

**En local, con el compose de `llm-service`** (necesitan el repo de `llm-service`; requiere
`LLM_CREDENTIALS_MASTER_KEY`, una clave base64 de 32 bytes, y que exista la red `tpi-platform`;
para pruebas locales sirve cualquiera, por ejemplo la que genera `openssl rand -base64 32`):

- **Tutor.** El overlay `compose.debug.yaml` publica el puerto 8086. Como no pasan por el Gateway,
  hay que mandar a mano los headers de identidad que en la plataforma pone él:

  ```bash
  curl -s -X POST http://localhost:8086/api/llm/tutor/interactions \
    -H 'Content-Type: application/json' \
    -H 'Idempotency-Key: 11111111-2222-3333-4444-555555555555' \
    -H 'X-Principal-Type: service' \
    -H 'X-Service-Id: practical-challenge-service' \
    -H 'X-Service-Scopes: llm.tutor.interact' \
    -d '{"attempt_id":"b1e2c3d4-0001-4a00-8000-000000000001","challenge_id":"b1e2c3d4-0002-4a00-8000-000000000002","course_cohort_id":"b1e2c3d4-0003-4a00-8000-000000000003","learner_id":"b1e2c3d4-0004-4a00-8000-000000000004","message":"No entiendo por qué mi recursión no corta","risk_level":"medium"}'
  ```

  Levanten el compose con `LLM_TUTOR_TRUSTEDSERVICE=practical-challenge-service` (su default local es
  `practice-service`). El perfil `workbench` (`compose.workbench.yaml`) saltea la autenticación por completo.
- **Evaluador.** Con el broker local `kafka-local` del mismo compose (`kafka-local:29092` dentro de su red;
  no se llama `event-bus` a propósito, para no chocar con el bus de la plataforma si también está levantado):
  publicar el `ATTEMPT_CLOSED` de la sección 6 en `llm.events` (con `kafka-console-producer.sh` dentro
  del contenedor de Kafka) y leer los `SCORE_*` del mismo tópico. El broker local crea el tópico solo; el de la
  plataforma no. Para apuntar al bus de la plataforma desde la mesh, `KAFKA_BOOTSTRAP=tpi-plataforma.tail767776.ts.net:9092`.

## 12. Estado de las pruebas y próximos pasos

**Lo que ya probamos de nuestro lado:**

| Qué | Resultado |
|---|---|
| Tutor con el bot, por HTTP | Respuesta normal, repetición de la `Idempotency-Key` con la misma respuesta, y los errores `401`, `403` y `422`. También forzamos un fallo del modelo y responde `200` con `state: unavailable` |
| Evaluador con el bot, con un broker Kafka local | Un `ATTEMPT_CLOSED` válido en `llm.events` produce un `SCORE_CALCULATED` en el mismo tópico con el intento (`attempt_id`) como key y `event_version: 1`; un `event_id` repetido no duplica el score; un evento inválido queda en la tabla `event_dead_letter`; un fallo del evaluador produce un `SCORE_DEFERRED` |
| Plataforma real (2026-09-28), con el bot | `llm-service` registrado en Eureka (`llm-service:8084`, `UP`). Tutor dentro de la mesh, sin `X-Delegated-User` y con `practical-challenge-service`: `200`, `completed`; JSON inválido: `400` `application/problem+json`. En el broker compartido, un `ATTEMPT_CLOSED` de prueba en `llm.events` devolvió `SCORE_CALCULATED` en unos 2 s, con el mismo `X-Request-Id` y trace-id; el grupo `tema-07-llm-service-group` quedó sin atraso |
| Modelo real, en una prueba puntual con un proveedor de prueba | El tutor respondió en español de forma socrática (en menos de 3 s en las dos llamadas que hicimos) y no entregó código ante un pedido directo de la solución. El evaluador devolvió puntajes válidos y distinguió un intento bueno (90) de uno malo (25), pero **puso el mismo valor en las cinco dimensiones**: el desglose por dimensión todavía no es confiable |

**Repetición en limpio (2026-09-20).** *(Esa corrida usó los tópicos anteriores. El 2026-09-27
volvimos a correr `probar-bot-evaluador.sh`, ya actualizado a `llm.events`, `event_version: 1`, key `attempt_id`,
`producer` `tema-07-llm-service` y group `tema-07-llm-service-group`, con el caso nuevo "sin `event_version`":
16 de 16 casos OK contra el compose local. Ese mismo día sumamos al script los headers de correlación y los
rechazos por `traceparent`, `X-Request-Id`, `producer` y `timestamp`, y lo volvimos a correr: 23 de 23 casos OK
contra el compose local, con cada evento inválido registrado en `event_dead_letter` con su propio motivo.)* Levantamos de cero el compose local de `llm-service` (bot, sin keys de
proveedor, broker Kafka local) y corrimos los casos de las secciones 3 y 6 con dos scripts que quedan en el repo de
`llm-service`: `scripts/probar-bot-tutor.sh` y `scripts/probar-bot-evaluador.sh`. Salen con error si algún caso
falla y se pueden repetir contra el mismo broker. Resultado: **todos los casos dieron OK, sin diferencias con lo
descrito en este documento**.

| Script | Casos que comprueba |
|---|---|
| `probar-bot-tutor.sh` | Mensaje normal (`200`, `completed`, `conversacion_id`); misma key y mismo cuerpo (respuesta idéntica); misma key con otro cuerpo (`422`); scope incorrecto y otro servicio (`403`); sin identidad delegada (`200`, como llama el Gateway); delegado distinto de `learner_id` (`403`); JSON inválido (`400`); `risk_level` inválido y campos ausentes (`422`); jailbreak (`200`, mensaje fijo). Los errores llegan como `application/problem+json` |
| `probar-bot-evaluador.sh` | `ATTEMPT_CLOSED` válido produce un `SCORE_CALCULATED` con el intento como key, `event_version: 1`, `producer` `tema-07-llm-service`, los headers `eventId` y `eventType`, el mismo `X-Request-Id` y trace-id del intento, y `evaluator` `fake` / `fake-evaluator-v1`; un `event_id` repetido, otro `event_type` y los eventos inválidos no producen un segundo score; sin `attempt_id`, con un `attempt_id` que no es UUID, con `transcript` que no es array, sin `event_version`, sin `traceparent` o con uno que no es W3C, sin `X-Request-Id`, con `producer` fuera de formato y con `timestamp` numérico quedan en `event_dead_letter`; el otro `eventType` no queda ahí; reenviar un intento ya evaluado con un `eventId` nuevo no produce un segundo score (una sola nota por intento) |

Los scripts no cubren `state: unavailable` ni `SCORE_DEFERRED`: el bot no los produce solo y hay que forzar el
fallo.

**Lo que todavía no está verificado:**

- El **ruteo por el API Gateway** con un token real: sin un token de ustedes no podemos probar el circuito
  completo (sin token el Gateway responde `401` antes de rutear). El Gateway no agrega la identidad delegada con un token de
  servicio (contrato del Gateway v3), y el tutor ya no la exige.
- Un `ATTEMPT_CLOSED` publicado por ustedes en el broker compartido: cuando publiquen el primero, lo vemos llegar y les confirmamos el `SCORE_*`.
- La calidad del evaluador con el modelo real, que falta calibrar.

**Próximos pasos, por equipo:**

| Quién | Qué |
|---|---|
| Equipo de la plataforma | Dar de alta a `practical-challenge-service` como cliente con el scope `llm.tutor.interact`; confirmar que `llm-service` está en la allowlist del Gateway |
| Notificaciones (dueño del bus) | Que §4.2 de `contratos-kafka` remita a nuestros payloads (`llm.events` y `llm.events.DLT` ya están creados) |
| Tema 05 | Confirmar los puntos de la sección 10; pedir el token con `llm.tutor.interact`, llamar al tutor por el Gateway y publicar su primer `ATTEMPT_CLOSED` en `llm.events` |
| `llm-service` | Responder dentro de los 3 s del Gateway antes de pasar al modelo real; calibrar el evaluador con el modelo real; resolver el reintento automático de los diferidos y el mapa cohorte → curso para la rúbrica |

## Anexo A · OpenAPI del tutor

Contrato ejecutable de `POST /api/llm/tutor/interactions`, para validar un cliente o generar uno. Es un
extracto del contrato completo de `llm-service` recortado al tutor; cuando difiera de las secciones 2 y 5,
avísennos. El número de versión que figura adentro (`2.0.0-proposed`) es el del archivo completo de
`llm-service` cuando se armó el extracto; el contrato completo vigente es el 3.20.0, y para ustedes rige la versión v7 de esta guía.

```yaml
openapi: 3.1.0
info:
  title: llm-service — tutor (extracto para Tema 05)
  version: 2.0.0-proposed
servers:
- url: "/api/llm"
paths:
  "/tutor/interactions":
    post:
      tags:
      - Practice
      summary: Solicita una respuesta pedagógica segura del tutor
      description: |
        Solo practice-service invoca esta operación. El alumno es el learner_id del cuerpo; el Gateway
        propaga traceparent y X-Request-Id. expected_solution es opcional y M2M: solo se usa en memoria para
        el guardarraíl anti-fuga; no se persiste, no se audita y nunca se devuelve.
        Un fallo del modelo NO es un error HTTP: responde 200 con state `unavailable`.
        Mismo Idempotency-Key + mismo cuerpo devuelve la misma respuesta sin volver a invocar al modelo.
      operationId: createTutorInteraction
      security:
      - serviceJwt:
        - llm.tutor.interact
      parameters:
      - "$ref": "#/components/parameters/IdempotencyKey"
      - "$ref": "#/components/parameters/Traceparent"
      - "$ref": "#/components/parameters/RequestId"
      requestBody:
        required: true
        content:
          application/json:
            schema:
              "$ref": "#/components/schemas/TutorInteractionRequest"
      responses:
        '200':
          description: Interacción procesada; state informa si la respuesta se entregó
            o el tutor no está disponible.
          headers:
            X-Request-Id:
              "$ref": "#/components/headers/RequestId"
          content:
            application/json:
              schema:
                "$ref": "#/components/schemas/TutorInteractionResponse"
        '401':
          description: Servicio o scope incorrecto (se exige practical-challenge-service
            con llm.tutor.interact).
          content:
            application/problem+json:
              schema:
                "$ref": "#/components/schemas/Problem"
        '403':
          description: X-Delegated-User presente pero inválido o distinto de learner_id.
          content:
            application/problem+json:
              schema:
                "$ref": "#/components/schemas/Problem"
        '404':
          description: El conversacion_id indicado no existe o pertenece a otro alumno
            (respuesta unificada anti-enumeración).
          content:
            application/problem+json:
              schema:
                "$ref": "#/components/schemas/Problem"
        '409':
          description: Se repitió una Idempotency-Key cuya primera solicitud todavía
            sigue en curso.
          content:
            application/problem+json:
              schema:
                "$ref": "#/components/schemas/Problem"
        '422':
          description: Cuerpo inválido (campo obligatorio ausente, message en blanco
            o risk_level fuera del enum), o Idempotency-Key ya usada con otro cuerpo.
          content:
            application/problem+json:
              schema:
                "$ref": "#/components/schemas/Problem"
components:
  parameters:
    IdempotencyKey:
      name: Idempotency-Key
      in: header
      required: true
      schema:
        type: string
        format: uuid
    Traceparent:
      name: traceparent
      in: header
      required: true
      schema:
        type: string
    RequestId:
      name: X-Request-Id
      in: header
      required: true
      schema:
        type: string
        maxLength: 128
  schemas:
    TutorInteractionRequest:
      type: object
      description: Los campos desconocidos se ignoran (lector tolerante), así que
        se pueden agregar campos sin romper.
      required:
      - attempt_id
      - challenge_id
      - course_cohort_id
      - learner_id
      - message
      - risk_level
      properties:
        attempt_id:
          type: string
          format: uuid
        challenge_id:
          type: string
          format: uuid
        course_cohort_id:
          type: string
          format: uuid
          description: Debe coincidir con el contexto autorizado por Practice.
        learner_id:
          type: string
          format: uuid
        message:
          type: string
          minLength: 1
        risk_level:
          type: string
          enum:
          - low
          - medium
          - high
          description: Lo fija Tema 05 según el tipo de desafío. Con `low` solo se
            compara el `expected_solution`; con `medium`/`high` además se reemplaza
            una respuesta con forma de código, con una regla más estricta en `high`.
        conversacion_id:
          type: string
          format: uuid
          description: Opcional. Agrupa turnos de una misma conversación; si no viene
            se abre una nueva y se devuelve su id.
        expected_solution:
          type: string
          writeOnly: true
          description: 'Opcional. Material sensible M2M: solo lo usa el guardarraíl
            de salida (en cualquier risk_level, también low), en memoria; no se persiste, loguea,
            audita ni devuelve. Si el mensaje del tutor la contiene, se reemplaza
            por una redirección socrática.'
    TutorInteractionResponse:
      type: object
      description: Se pueden agregar campos opcionales sin romper a quien ya consume
        (lector tolerante).
      required:
      - message
      - state
      - conversacion_id
      properties:
        message:
          type: string
          description: Siempre presente. En `completed`, el mensaje del tutor (nunca
            la solución); en `unavailable`, un aviso fijo.
        state:
          type: string
          enum:
          - completed
          - blocked
          - unavailable
          description: "`blocked` está reservado para la variante con streaming y
            hoy no se produce (cuando el guardarraíl actúa se sustituye el mensaje
            y queda `completed`), pero el consumidor debe manejarlo para no romperse
            cuando se use."
        conversacion_id:
          type: string
          format: uuid
        origin:
          type: string
          enum:
          - model
          - guardrail_input
          - guardrail_output
          - unavailable
          - rules
          description: "Opcional. De dónde salió el texto de message: model (lo generó el modelo, aunque se le haya ocultado código); guardrail_input (aviso fijo: el mensaje del alumno se cortó antes de llegar al modelo); guardrail_output (texto de reemplazo: la respuesta del modelo se descartó); unavailable (aviso fijo: el modelo no pudo responder); rules (pregunta guía elegida por reglas de un catálogo porque el modelo no pudo responder; desde la 3.20.0). Ausente en respuestas repetidas con una Idempotency-Key completada antes de la versión 3.9.0."
        incident_reason:
          type: string
          description: "Opcional. Motivo cuando hubo una intervención o una caída; ausente en una respuesta normal. Valores: jailbreak, intent_asks_solution, intent_manipulation, intent_off_topic, intent_offensive (con origin guardrail_input); codigo_reemplazado, fuga_solucion (con origin guardrail_output); codigo_oculto (con origin model); provider_unavailable (con origin unavailable); ai_disabled (con origin unavailable). Puede sumar valores: un cliente debe tratar uno desconocido como una intervención sin clasificar."
    Problem:
      type: object
      description: RFC 7807. `codigo` (código estable de error) está reservado y hoy
        no se emite; no depender de él.
      required:
      - type
      - title
      - status
      - detail
      - request_id
      properties:
        type:
          type: string
          format: uri-reference
        title:
          type: string
        status:
          type: integer
        detail:
          type: string
        instance:
          type: string
          format: uri-reference
        codigo:
          type: string
        request_id:
          type: string
  headers:
    RequestId:
      description: Correlación recibida, devuelta sin cambios.
      schema:
        type: string
  securitySchemes:
    serviceJwt:
      type: http
      scheme: bearer
      bearerFormat: JWT
```

## Anexo B · AsyncAPI de los eventos Kafka

Contrato ejecutable de lo que les toca en `llm.events`: `ATTEMPT_CLOSED`, `SCORE_CALCULATED` y
`SCORE_DEFERRED`. Es un extracto del contrato completo de `llm-service` (`docs/contracts/llm-service.asyncapi.yaml`
v5.0.1), recortado a esos tres eventos. Ojo con la perspectiva: las operaciones están descriptas **desde
`llm-service`**, así que `receive` significa que nosotros leemos (ustedes publican) y `send` que nosotros
publicamos (ustedes leen). El bus tiene dos direcciones: `event-bus:29092` dentro de la red de Docker de la
plataforma y `tpi-plataforma.tail767776.ts.net:9092` desde la mesh, que es la que usan los equipos. `llm.events` ya existe en
el broker compartido (`x-topic-status: available`).

```yaml
asyncapi: 3.0.0
info:
  title: llm-service — eventos Kafka (extracto para Tema 05)
  version: 5.0.1
servers:
  eventBus:
    host: event-bus:29092
    protocol: kafka
    description: >
      Bus de la plataforma, dentro de su red de Docker. Variable de entorno KAFKA_BOOTSTRAP. group-id de
      llm-service = tema-07-llm-service-group (contratos-kafka v2 §9); cada consumidor usa el suyo.
  mesh:
    host: tpi-plataforma.tail767776.ts.net:9092
    protocol: kafka
    description: >
      El mismo bus visto desde la mesh (Tailscale), donde despliega cada equipo. Variable KAFKA_BOOTSTRAP.
channels:
  llm.events:
    address: llm.events
    x-topic-status: available
    description: >
      Tópico del dominio Evaluación LLM (Tema 07). Mezcla varios event_type con payloads distintos: cada consumidor
      filtra por event_type y descarta el resto. Message Key = attempt_id para ATTEMPT_CLOSED y SCORE_*. Extracto:
      solo los tres event_type que le tocan a Tema 05.
    messages:
      attemptClosed: { $ref: '#/components/messages/AttemptClosed' }
      scoreCalculated: { $ref: '#/components/messages/ScoreResult' }
      scoreDeferred: { $ref: '#/components/messages/DeferredScore' }
operations:
  consumeAttemptClosed:
    action: receive
    channel: { $ref: '#/channels/llm.events' }
    x-implementation-status: implemented
  publishScoreCalculated:
    action: send
    channel: { $ref: '#/channels/llm.events' }
    x-implementation-status: implemented
  publishScoreDeferred:
    action: send
    channel: { $ref: '#/channels/llm.events' }
    x-implementation-status: implemented
components:
  messages:
    AttemptClosed:
      headers: { $ref: '#/components/schemas/MessageHeaders' }
      payload: { $ref: '#/components/schemas/AttemptClosedEvent' }
    ScoreResult:
      headers: { $ref: '#/components/schemas/MessageHeaders' }
      payload: { $ref: '#/components/schemas/ScoreCalculatedEvent' }
    DeferredScore:
      headers: { $ref: '#/components/schemas/MessageHeaders' }
      payload: { $ref: '#/components/schemas/ScoreDeferredEvent' }
  schemas:
    MessageHeaders:
      type: object
      description: >
        Headers del mensaje Kafka (no forman parte del envelope JSON). La correlación nunca va en el payload.
        event_version no se repite como header: va solo en el envelope.
      required: [eventId, eventType, traceparent, X-Request-Id]
      properties:
        eventId: { type: string, format: uuid, description: "Repite envelope.event_id." }
        eventType: { type: string, description: "Repite envelope.event_type." }
        traceparent: { type: string, description: "W3C trace context válido." }
        X-Request-Id: { type: string, description: "Id de correlación obligatorio." }
    Envelope:
      type: object
      description: >
        Envelope común de plataforma (skill `contratos-kafka` v2 de Notificaciones, §2). Son exactamente estos
        seis campos, todos obligatorios. No renombrar, quitar ni agregar campos.
      required: [event_id, event_type, event_version, timestamp, producer, payload]
      additionalProperties: false
      properties:
        event_id: { type: string, format: uuid, description: "UUID único de esta instancia del evento." }
        event_type:
          type: string
          description: "Hecho del dominio ya ocurrido, MAYÚSCULAS_CON_GUION_BAJO, p.ej. MESSAGE_UNBLOCKED (§3)."
        event_version:
          type: integer
          const: 1
          description: >
            Versión del contrato del payload. La plataforma acepta solo `1`. Un ATTEMPT_CLOSED que llega sin
            event_version o con otro valor se rechaza a `event_dead_letter`.
        timestamp: { type: string, format: date-time, description: "Momento en que ocurrió, ISO-8601 en UTC." }
        producer:
          type: string
          description: >
            Microservicio emisor con formato `tema-XX-service-name` (contratos-kafka v2 §2). llm-service publica
            `tema-07-llm-service` (propiedad llm.kafka.producer).
        payload: { type: object, description: "Datos específicos del event_type (§2)." }
    AttemptClosedEvent:
      description: >
        PROVISORIO — contrato de entrada aún en convergencia con Tema 05 (productor). llm-service solo lee los
        campos listados; los desconocidos se ignoran.
      allOf:
        - $ref: '#/components/schemas/Envelope'
        - type: object
          properties:
            event_type: { const: ATTEMPT_CLOSED }
            payload:
              type: object
              required: [attempt_id, course_cohort_id, learner_id, transcript]
              properties:
                attempt_id: { type: string, format: uuid }
                course_cohort_id: { type: string, format: uuid }
                learner_id: { type: string, format: uuid }
                transcript: { type: array, items: { type: object } }
    ScoreCalculatedEvent:
      description: >
        PROVISORIO — propuesta de llm-service, todavía sin validar con Tema 05 (consumidor).
        Implementado en AttemptEvaluationService; el campo `score` lo calcula el código con los pesos
        fijos de la rúbrica, no el modelo (RF-IA-15).
      allOf:
        - $ref: '#/components/schemas/Envelope'
        - type: object
          properties:
            event_type: { const: SCORE_CALCULATED }
            payload:
              type: object
              required: [attempt_id, course_cohort_id, learner_id, rubric_version_id, score, dimensions, evaluator]
              properties:
                attempt_id: { type: string, format: uuid }
                course_cohort_id: { type: string, format: uuid }
                learner_id: { type: string, format: uuid }
                rubric_version_id: { type: string, format: uuid }
                score: { type: integer, minimum: 0, maximum: 100, description: "Agregado ponderado, redondeado." }
                dimensions:
                  type: object
                  required: [autonomy, clarity, progression, compliance, efficiency]
                  additionalProperties: false
                  properties:
                    autonomy: { type: integer, minimum: 0, maximum: 100 }
                    clarity: { type: integer, minimum: 0, maximum: 100 }
                    progression: { type: integer, minimum: 0, maximum: 100 }
                    compliance: { type: integer, minimum: 0, maximum: 100 }
                    efficiency: { type: integer, minimum: 0, maximum: 100 }
                evaluator:
                  type: object
                  required: [provider, model]
                  properties:
                    provider: { type: string, description: "`fake` en modo test." }
                    model: { type: string, description: "`fake-evaluator-v1` en modo test." }
    ScoreDeferredEvent:
      description: >
        PROVISORIO — propuesta de llm-service, todavía sin validar con Tema 05. Se publica cuando el
        intento no se pudo evaluar ahora; `retry_from` es un instante ISO-8601 sugerido para reintentar.
      allOf:
        - $ref: '#/components/schemas/Envelope'
        - type: object
          properties:
            event_type: { const: SCORE_DEFERRED }
            payload:
              type: object
              required: [attempt_id, course_cohort_id, learner_id, reason, retry_from]
              properties:
                attempt_id: { type: string, format: uuid }
                course_cohort_id: { type: string, format: uuid }
                learner_id: { type: string, format: uuid }
                reason: { type: string, enum: [MODEL_UNAVAILABLE, INVALID_MODEL_RESPONSE, RUBRIC_UNAVAILABLE] }
                retry_from: { type: string, format: date-time }
```

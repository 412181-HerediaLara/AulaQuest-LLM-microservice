# Kafka — estándar de eventos de la plataforma

> **Fuente vigente:** la skill **`contratos-kafka`** del Skill Hub (v3), del grupo de Social y Notificaciones
> (Tema 11), dueño del broker. Copia local: [`.skill-hub/contratos-kafka.md`](../../.skill-hub/contratos-kafka.md).
> Este documento resume lo que exige y separa **qué manda la plataforma** de **qué conservamos nosotros**. El
> contrato ejecutable de `llm-service` es [`llm-service.asyncapi.yaml`](llm-service.asyncapi.yaml) v5.0.1.
>
> **Reemplaza** a la transcripción del `KAFKA.pdf` de la cátedra (2026-09-20 a 2026-09-27), que no tenía
> `event_version` y dejaba los tópicos sin asignar. Antes hubo un estándar con `event_version` y `event_type` con
> guiones (retirado el 2026-09-22; ver [`registro/2026-09-20-estandar-kafka-del-pdf.md`](../registro/2026-09-20-estandar-kafka-del-pdf.md)).
> El historial completo está al pie del AsyncAPI.

Marcas usadas abajo: **[plataforma]** lo exige `contratos-kafka` · **[nuestro]** lo decidimos nosotros y la
plataforma no lo contradice · **[pendiente]** falta que Notificaciones lo defina o lo haga.

## 1. Vocabulario

| Concepto | Qué significa | En este proyecto |
|---|---|---|
| Dominio | Una capacidad de negocio autónoma (bounded context), dueña de un tópico | Evaluación LLM (Tema 07) |
| Emisor | El microservicio que genera un hecho y quiere comunicarlo | `llm-service` (publica `SCORE_CALCULATED`, `MESSAGE_UNBLOCKED`…) |
| Producer | El código que publica el evento en Kafka | `KafkaEventProducer` + `EventOutboxRelay` |
| Kafka | El intermediario que recibe, guarda y distribuye los eventos | el bus de la plataforma, `event-bus:29092` |
| Receptor | El microservicio que recibe un evento que le interesa | `llm-service` consume `ATTEMPT_CLOSED` |
| Consumer | El código que escucha y procesa los mensajes | `PracticeAttemptClosedListener` |

## 2. Contrato del evento (envelope) **[plataforma]**

Todo lo emitido se publica **en inglés**, como **JSON plano**, con este contrato. Los seis campos son obligatorios:

```json
{
  "event_id": "123e4567-e89b-12d3-a456-426614174000",
  "event_type": "SCORE_CALCULATED",
  "event_version": 1,
  "timestamp": "2026-09-19T23:53:00Z",
  "producer": "tema-07-llm-service",
  "payload": {}
}
```

| Campo | Obligatorio | Función |
|---|---|---|
| `event_id` | Sí | Identifica unívocamente el evento (UUID); base de la idempotencia |
| `event_type` | Sí | Indica qué ocurrió |
| `event_version` | Sí | Versión del contrato del payload. **Debe ser exactamente `1`**: la plataforma rechaza cualquier otro valor o su ausencia |
| `timestamp` | Sí | Momento en que ocurrió (ISO-8601, UTC) |
| `producer` | Sí | Microservicio emisor, formato `tema-XX-service-name`. El nuestro: **`tema-07-llm-service`** (propiedad `llm.kafka.producer`) |
| `payload` | Sí | Datos específicos del evento |

`event_version` va **solo en el body**, no como header. En `llm-service` es la constante
`EventEnvelope.CURRENT_VERSION`; el outbox no la persiste por evento (hoy no hace falta, porque solo existe la 1).

> ⚠️ **`timestamp`: formato contractual.** El contrato exige texto ISO-8601 UTC terminado en `Z`, como
> `"2026-09-19T23:53:00Z"` (se aceptan fracciones de segundo), y `llm-service` publica esa forma. El consumidor
> rechaza a `event_dead_letter`, antes de reservar el `event_id`, un `ATTEMPT_CLOSED` con `timestamp` ausente,
> numérico, con otro offset o que no sea ISO-8601; lo mismo con un `producer` fuera de `tema-XX-service-name` o sin
> los headers `traceparent` (W3C válido) y `X-Request-Id` (1 a 200 caracteres).

## 3. `event_type` **[plataforma]**

- En inglés, `SCREAMING_SNAKE_CASE`: `CHALLENGE_COMPLETED`, y en este proyecto `ATTEMPT_CLOSED`,
  `SCORE_CALCULATED`, `SCORE_DEFERRED`, `MESSAGE_UNBLOCKED`.
- Nombra un **hecho que ya ocurrió**, no una orden.
- Una vez publicado, se mantiene estable.

## 4. Tópicos: un dominio, un tópico **[plataforma]**

- Cada dominio de negocio es dueño de **un único tópico** `<dominio>.events` (más su `<dominio>.events.DLT`).
  Por él viaja todo lo que el dominio emite **y todo lo que se le dirige**; el hecho se distingue por `event_type`.
  No se crean tópicos por microservicio ni por acción.
- **Ningún grupo crea tópicos.** Los crea Notificaciones en `tpi-system-compose/event-bus/init-topics.sh`, y el
  broker tiene la auto-creación deshabilitada.

Tópicos que usa `llm-service`:

| Tópico | `event_type` | Publica | Consume | Estado en el broker compartido |
|---|---|---|---|---|
| `llm.events` | `ATTEMPT_CLOSED` | practice-service (Tema 05) | `llm-service` | 🔴 asignado en `contratos-kafka`, **no creado todavía** |
| `llm.events` | `SCORE_CALCULATED`, `SCORE_DEFERRED` | `llm-service` | practice-service (Tema 05) | 🔴 ídem |
| `llm.events` | `MESSAGE_UNBLOCKED` | `llm-service` | chat / notifications | 🔴 ídem |
| `llm.events` | `CALIBRATION_*`, `JAILBREAK_INCIDENT_DETECTED` (propuestos) | `llm-service` | cursos, admin | 🔴 ídem |
| `courses.events` | `COURSE_MATERIAL_PUBLISHED`, `COURSE_MATERIAL_RETIRED` | courses-service (Tema 02) | `llm-service` | ✅ existe |
| `courses.events` | `COURSE_COHORT_ARCHIVED` (`COURSE_ARCHIVED` se sigue aceptando como legado) | courses-service (Tema 02) | `llm-service` | ✅ existe |
| `llm.events` | `VERIFICATION_RESULT` | `llm-service` | sin consumidor en este repositorio | ✅ existe |
| `llm.events` | `MATERIAL_INDEXED`, `MATERIAL_INDEXING_FAILED` | `llm-service` | courses-service (Tema 02) | ✅ existe |
| `llm.events` | `EVALUATOR_UNAVAILABLE`, `EVALUATOR_RECOVERED`, `SCORE_DEFERRED_RETRY_EXHAUSTED`, `SCORE_CALCULATED`, `SCORE_MODIFIER_APPLIED`, `SKILL_INCIDENT_OPENED` | `llm-service` (los dos últimos sin productor todavía) | `llm-service` (avisos, un grupo por consumidor, `auto.offset.reset=latest`) | ✅ existe |
| `llm.events` | `PROVIDER_CREDENTIAL_CREATED`, `_UPDATED`, `_SECRET_ROTATED`, `_DISABLED`, `_FUNDS_TOPPED_UP`, `_FUNDS_SET` (propuestos, issue 511; apagados por `llm.credentials.audit-events.enabled`) | `llm-service` | backoffice (Tema 12) | ✅ existe |
| `courses.events` | `COURSE_COHORT_AI_TOGGLED` (propuesto) | courses-service (Tema 02) | `llm-service` | ✅ existe |
| `administration.events` | `MODEL_CHANGED` (propuesto) | backoffice (Tema 12) | `llm-service` | ✅ existe |

- Los nombres anteriores (`practice-events`, `evaluation-events`, `moderation-events`, `practice.events`,
  `llm.evaluation.results`, `llm.moderation.events`) quedan **retirados**; `contratos-kafka` los lista como alias
  que migran a `llm.events`.
- **Dead-letter [nuestro]:** la plataforma define `llm.events.DLT`, pero `llm-service` **no publica ahí**: los
  mensajes rechazados quedan en la tabla `event_dead_letter` con el motivo.
- **Payloads [nuestro]:** los ejemplos de payload de `llm.events` en `contratos-kafka` §4.2 son ilustrativos y no
  coinciden con los nuestros. Mandan los del AsyncAPI, que define el dueño del dominio.

## 5. Conexión al bus y configuración **[plataforma]**

Los dos lados usan **Spring for Apache Kafka** (`org.springframework.kafka:spring-kafka`) y publican **texto
JSON plano** con `StringSerializer` / `StringDeserializer`. No se usan `JsonSerializer`/`JsonDeserializer` con
headers de tipo (`__TypeId__`) ni JAR compartidos entre equipos.

```yaml
spring:
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP:event-bus:29092}
    producer:
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.apache.kafka.common.serialization.StringSerializer
    consumer:
      group-id: tema-07-llm-service-group      # propio, formato tema-XX-service-group
      auto-offset-reset: earliest
      enable-auto-commit: false
      key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
      value-deserializer: org.apache.kafka.common.serialization.StringDeserializer
```

- El bus se llama `event-bus` y escucha en `29092` dentro de la red de Docker; la variable es `KAFKA_BOOTSTRAP`.
  En local, el compose de `llm-service` usa su propio broker `kafka-local:29092`, que sí crea tópicos solo.
- **`group-id`:** propio de cada microservicio, formato `tema-XX-service-group`, nunca el de otro grupo. El de
  `llm-service` es **`tema-07-llm-service-group`** (constante `PracticeAttemptClosedListener.CONSUMER_GROUP`).
  En el modo shadow Kafka está apagado.

## 6. Message Key **[plataforma]**

La key es el **id del agregado de negocio**, para que los eventos de una misma entidad caigan en la misma
partición y se procesen en orden:

| `event_type` | Key |
|---|---|
| `ATTEMPT_CLOSED`, `SCORE_CALCULATED`, `SCORE_DEFERRED` | `attempt_id` |
| `MESSAGE_UNBLOCKED` | `message_id` |
| `CALIBRATION_*` (propuestos) | `rubric_version_id` |
| `PROVIDER_CREDENTIAL_*` (propuestos, issue 511) | `credential_id` |

El orden solo está garantizado dentro de una misma key.

## 7. Un evento por hecho de negocio **[plataforma]**

- No se publica un evento por consumidor si representan el mismo hecho.
- No se mete en el evento «todos los datos posibles por si algún microservicio los necesita».
- El evento lleva lo necesario para **describir el hecho** y que los consumidores reaccionen.

## 8. Consumo de un tópico con varios `event_type` **[plataforma]**

Como `llm.events` mezcla varios `event_type` con payloads distintos (incluidos los que publica el propio
`llm-service`), no se puede tipar el listener con un único payload: se lee el cuerpo como `String`/`JsonNode`,
se **filtra por `event_type`** y se descarta el resto.

```java
@KafkaListener(topics = "llm.events", groupId = "tema-07-llm-service-group")
public void onMessage(String rawValue) { /* solo ATTEMPT_CLOSED; lo demás se ignora */ }
```

`llm-service` ignora cualquier `event_type` distinto de `ATTEMPT_CLOSED` **antes** de reservar el `event_id`, así
no registra como consumidos sus propios `SCORE_*` ni los eventos de otros.

## 9. Correlación **[nuestro]**

`traceparent` y `X-Request-Id` viajan como **headers del mensaje Kafka**, nunca en el `payload`
([`llm-service-kafka-contract`](../../.skill-hub/llm-service-kafka-contract.md)).
Además publicamos los headers `eventId` y `eventType` para filtrar sin deserializar.

## 10. Publicación y consumo confiables **[nuestro]**

- **Outbox transaccional:** el evento se guarda en `event_outbox` en la misma transacción que el cambio de estado y
  `EventOutboxRelay` lo publica. Nadie llama a `KafkaTemplate#send` desde lógica de negocio.
- **Entrega al menos una vez:** el bus puede reentregar. Todo consumidor deduplica por `event_id`
  (`kafka_consumed_events`).
- **Mensaje inválido** (JSON roto, sin `event_id`, `event_version` distinto de 1, payload incompleto): no bloquea la
  partición; queda en `event_dead_letter` con el motivo.
- Acks `all`; confirmar el offset después de procesar.

## 11. Versionado y evolución **[plataforma]**

La plataforma acepta solo `event_version: 1`. Por lo tanto:

- Solo cambios **compatibles** (agregar campos opcionales al `payload`); los consumidores **ignoran campos
  desconocidos**.
- Un cambio incompatible (renombrar, quitar, cambiar el tipo de un campo) se **avisa antes por escrito** a los
  consumidores y se coordina con Notificaciones; no se hace unilateralmente.
- No se agregan ni se renombran campos del envelope.

## 12. Puntos abiertos con Notificaciones **[pendiente]**

1. Crear `llm.events` y `llm.events.DLT` en el broker compartido.
2. Confirmar que el `ATTEMPT_CLOSED` de practice-service viaja por `llm.events` (el dominio de práctica no figura
   en `contratos-kafka`).
3. Que `contratos-kafka` §4.2 remita a nuestro AsyncAPI para los payloads del dominio LLM.
4. Ratificar texto ISO-8601 UTC como forma canónica de `timestamp`.

Registro detallado en [`../07-planificacion-y-trabajo-equipo/11-equipos/notifications-service/pendientes.md`](../07-planificacion-y-trabajo-equipo/11-equipos/notifications-service/pendientes.md).

## 13. Reglas para asistentes y agentes de IA

**Deben:** usar exactamente los seis campos del envelope, con `event_version: 1`; escribir `event_type` en
`MAYÚSCULAS_CON_GUION_BAJO`; publicar todo en inglés como JSON plano; publicar y consumir los eventos del dominio
LLM en `llm.events`, filtrando por `event_type`; usar como key el id del agregado; usar `producer`
`tema-07-llm-service` y `group-id` `tema-07-llm-service-group`; leer el bus de `KAFKA_BOOTSTRAP` con default
`event-bus:29092`.

**No deben:** crear tópicos ni volver a los nombres retirados; quitar `event_version` ni publicar un valor distinto
de 1; publicar en `llm.events.DLT`; tomar los payloads de ejemplo de `contratos-kafka` §4.2 como los reales; meter
datos «por si acaso» en un evento; poner ids de traza en el `payload`; inventar contratos marcados como
pendientes: se pide la decisión al equipo.

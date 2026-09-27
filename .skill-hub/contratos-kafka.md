---
slug: contratos-kafka
title: Contratos de Eventos Apache Kafka
description: Especificación técnica del contrato de eventos, envelope estándar y tópicos del bus de Apache
  Kafka.
when_to_use: Usar al publicar o consumir eventos en Kafka, definir payloads de eventos, configurar productores
  o consumidores.
stack: shared
type: contract
owning_team: Social y Notificaciones
version: 1
tags:
- contratos
- event-envelope
- eventos
- kafka
- notificaciones
- spring-kafka
- topics
---

## Rule

Todos los microservicios del sistema se comunican de forma asíncrona mediante el bus de eventos de Apache Kafka utilizando el sobre estándar EventEnvelope<T> con payload tipado y versionado explícito mediante eventVersion. Queda terminantemente prohibido crear nuevos tópicos en el broker sin coordinar previamente con el equipo de notificaciones.

# Contratos de Eventos — Apache Kafka

> Documento de referencia para IA / equipo de desarrollo sobre el contrato de eventos usado en el bus de Kafka del TPI.

## 1. Concepto general

Kafka funciona como un bus de eventos que permite que los microservicios se comuniquen de forma desacoplada, asíncrona y escalable.

| Concepto | Qué significa | En TPI |
|---|---|---|
| Emisor | El microservicio que genera un hecho/evento y quiere comunicarlo | `challenges-service` |
| Producer | El componente/código que publica ese evento en Kafka | Código Kafka Producer dentro de `challenges-service` |
| Kafka | El intermediario que recibe, almacena y distribuye los eventos | Kafka / topic `challenges.events` |
| Receptor | El microservicio que recibe un evento que le interesa | `notifications-service` o `ranking-service` |
| Consumer | El componente/código que escucha y procesa los mensajes de Kafka | `ChallengeEventConsumer` |

## 2. Contrato del evento

```json
{
  "eventId": "123e4567-e89b-12d3-a456-426614174000",
  "eventType": "EVENT_RESULT",
  "eventVersion": 1,
  "timestamp": "2026-09-19T23:53:00Z",
  "producer": "tema-XX-service-name",
  "payload": {}
}
```

| Field | Obligatorio | Función |
|---|---|---|
| `eventId` | Sí | Identifica unívocamente el evento (`UUID`) |
| `eventType` | Sí | Indica qué ocurrió |
| `eventVersion` | Sí | Versión del contrato del evento (`int`), permite evolucionar el payload de forma explícita y controlada |
| `timestamp` | Sí | Momento en que ocurrió |
| `producer` | Sí | Microservicio que produjo el evento |
| `payload` | Sí | Datos específicos del evento, tipado (`T`) |

> **Nota:** Todo lo emitido se publica en inglés y bajo este contrato.

## 3. Tópicos disponibles

### Product Domains

1. `courses.events`
2. `courses.events.DLT`
3. `challenges.events`
4. `challenges.events.DLT`

### Notifications y LLMs

5. `system.events`
6. `system.events.DLT`
7. `system.moderation.events`
8. `system.moderation.events.DLT`
9. `mail.events`
10. `mail.events.dlt` — ojo: minúscula, es el DLQ único para mail (ver `DeadLetterTopicResolver.java:16-20`)
11. `mail.events.retry.short`
12. `mail.events.retry.standard`
13. `mail.events.retry.quota`

### Marketplace

14. `market.events`
15. `market.events.DLT`

### Sandbox

16. `sandbox.events`
17. `sandbox.events.DLT`

### Security / Audit

18. `identity.audit.events`
19. `identity.audit.events.DLT`

### Backoffice / Administration

20. `administration.events`
21. `administration.events.DLT`

> **Nota:** los tópicos que consume `notifications-service` están mapeados en `config/KafkaTopicsProperties.java:11-36`: `courses.events`, `challenges.events`, `system.events`, `system.moderation.events`, `mail.events` + las 3 retry lanes + `mail.events.dlt`.

> **Nota:** No se le permite a los grupos crear nuevos tópicos. Si necesitan uno, avisan al grupo de notificaciones.

## 4. Envelope del evento

El evento se envuelve en un `EventEnvelope<T>` genérico, que tipa el payload y versiona el contrato mediante `eventVersion`.

```java
public record EventEnvelope<T>(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant timestamp,
    String producer,
    T payload
)
```

| Aspecto | Detalle |
|---|---|
| Versionado | `eventVersion` (int) permite versionar cambios en el payload de forma explícita y controlada |
| Tipado | Genérico parametrizado `EventEnvelope<T>`; el `payload` es de tipo `T` |
| Seguridad de tipos | El consumer recibe el payload ya tipado en compilación (no requiere parsear/castear manualmente) |

## 5. Ejemplo de Emisor (Producer)

Ambos microservicios (emisor y receptor) necesitan la dependencia `spring-kafka`:

```xml
<dependency>
  <groupId>org.springframework.kafka</groupId>
  <artifactId>spring-kafka</artifactId>
</dependency>
```

### Contrato común del evento

```java
package com.example.events;

import java.time.Instant;
import java.util.UUID;

public record EventEnvelope<T>(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant timestamp,
    String producer,
    T payload
) {}
```

Representa:

```json
{
  "eventId": "...",
  "eventType": "CHALLENGE_COMPLETED",
  "eventVersion": 1,
  "timestamp": "2026-09-19T23:53:00Z",
  "producer": "challenges-service",
  "payload": {}
}
```

### application.yml (Producer)

```yaml
spring:
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP:event-bus:29092}
    producer:
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.springframework.kafka.support.serializer.JsonSerializer
```

### Payload específico del evento

```java
package com.example.events;

public class ChallengeCompletedPayload {
    private String studentId;
    private String challengeId;

    public ChallengeCompletedPayload() {
    }

    public ChallengeCompletedPayload(
        String studentId,
        String challengeId
    ) {
        this.studentId = studentId;
        this.challengeId = challengeId;
    }
    // getters y setters
}
```

Evento completo resultante: `EventEnvelope<ChallengeCompletedPayload>`

Publicación en código:

```java
EventEnvelope<ChallengeCompletedPayload> event = new EventEnvelope<>(
    UUID.randomUUID(),
    "CHALLENGE_COMPLETED",
    1, // eventVersion
    Instant.now(),
    "challenges-service",
    new ChallengeCompletedPayload("std-101", "ch-50")
);
```

## 6. Ejemplo de Receptor (Consumer)

### application.yml (Consumer)

```yaml
spring:
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP:event-bus:29092}
    consumer:
      group-id: notifications-service
      auto-offset-reset: earliest
      key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
      value-deserializer: org.springframework.kafka.support.serializer.JsonDeserializer
      properties:
        spring.json.trusted.packages: "com.example.*"
```

### Consumer genérico

```java
package com.example.kafka;

@Service
public class ChallengeEventConsumer {

    @KafkaListener(
        topics = "challenges.events",
        groupId = "notifications-service"
    )
    public void consume(EventEnvelope<?> event) {
        System.out.println("Received event: " + event.eventType()
            + " (v" + event.eventVersion() + ")");

        if ("CHALLENGE_COMPLETED".equals(event.eventType())) {
            System.out.println("Challenge completed!");
            // Procesar evento
            // Crear notificación
        }
    }
}
```

> Al ser `record`, los getters de `EventEnvelope<T>` se llaman como los campos (`event.eventType()`, `event.payload()`, `event.eventVersion()`, etc.), no `getEventType()`.

### Consumer tipado

El tipo de consumer depende de cómo se define el payload.

**Notifications:**

```java
@KafkaListener(
    topics = "challenges.events",
    groupId = "notifications-service"
)
public void consume(EventEnvelope<ChallengeCompletedPayload> event) {
    String studentId = event.payload().getStudentId();
    String challengeId = event.payload().getChallengeId();
    // Crear notificación
}
```

**Ranking:**

```java
@KafkaListener(
    topics = "challenges.events",
    groupId = "ranking-service"
)
public void consume(EventEnvelope<ChallengeCompletedPayload> event) {
    Integer score = event.payload().getScore();
    String studentId = event.payload().getStudentId();
    // Actualizar ranking
}
```

## 7. Ejemplo real de evento publicado

```json
{
  "eventId": "123",
  "eventType": "CHALLENGE_COMPLETED",
  "eventVersion": 1,
  "timestamp": "2026-09-20T14:30:00Z",
  "producer": "challenges-service",
  "payload": {
    "studentId": "std-101",
    "challengeId": "ch-50",
    "score": 95,
    "attemptNumber": 2,
    "language": "JAVA"
  }
}
```

Cómo consumen distintos servicios el mismo evento:

- **Notifications** → usa `studentId`, `challengeId`
- **Ranking** → usa `score`
- **Analytics** → usa todos los campos

```
challenges.events
        |
   -----------------
   |       |       |
Notifications  Ranking  Analytics
   |             |          |
studentId       score      todos
challengeId
```

## 8. Buenas prácticas / reglas de diseño del contrato

- **No** se debe crear un evento distinto por cada consumidor si representan el **mismo hecho de negocio**.
- **No** "meter todos los datos posibles" en un evento por si algún microservicio los necesita en el futuro.
- El evento debe contener la información necesaria para describir el hecho ocurrido y permitir que sus consumidores reaccionen, pero **no** debe convertirse en un contenedor de todos los datos posibles.
- No se permite a los grupos crear nuevos tópicos por su cuenta; deben coordinarlo con el grupo de notificaciones.
- Todo evento se publica en inglés y respetando el contrato definido (envelope + payload tipado).

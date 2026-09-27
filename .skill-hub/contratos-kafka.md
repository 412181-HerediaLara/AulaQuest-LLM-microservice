---
slug: contratos-kafka
title: Contratos de Eventos Apache Kafka
description: Especificación técnica oficial de arquitectura DDD, regla de 1 dominio = 1 tópico general,
  envelope de 6 campos con eventVersion obligatorio y catálogo de payloads.
when_to_use: Usar al publicar o consumir eventos en Kafka, definir payloads de eventos, configurar productores
  o consumidores.
stack: shared
type: contract
owning_team: Social y Notificaciones
version: 3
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

Todos los microservicios del sistema se comunican de forma asíncrona mediante el bus de Apache Kafka respetando estrictamente la arquitectura por Dominios (DDD): cada dominio de negocio es dueño de un único tópico canónico general <dominio>.events y la naturaleza del hecho se define mediante el campo eventType. Todo mensaje debe publicarse en texto JSON plano respetando el sobre canónico de 6 campos con eventVersion: 1 estrictamente obligatorio. Queda terminantemente prohibido crear tópicos nuevos sin autorización del equipo de Social y Notificaciones (Tema 11).
# Contratos de Eventos — Apache Kafka

> **Documento Oficial de Referencia Técnica y Arquitectura de Integración Orientada a Eventos para el TPI.**
> **Autoridad de Infraestructura y Gobierno del Broker:** Tema 11 — Social y Notificaciones.

---

## 1. Arquitectura del Bus y Definición de Dominios (DDD)

El bus de Apache Kafka funciona como el sistema nervioso central del sistema distribuido, permitiendo que los 12 microservicios interactúen de manera asíncrona, tolerante a fallos y altamente desacoplada.

### ¿Cómo se establece un Dominio en este sistema?

La arquitectura sigue los principios de **Domain-Driven Design (DDD)** y eventos de dominio (*Domain Events*):

1. **Un Dominio es un Bounded Context (Contexto Delimitado):**
   Un dominio representa una capacidad de negocio autónoma y cohesiva (por ejemplo: *Cursos*, *Desafíos*, *Evaluación LLM*, *Notificaciones*, *Mercado*). No se modela la mensajería en función de la topología física de microservicios ni de acciones puntuales.

2. **Regla de Plataforma: 1 Dominio = 1 Tópico General (`<dominio>.events`):**
   Cada dominio de negocio es dueño de un único tópico canónico general en el broker:
   $$\mathbf{\langle dominio \rangle}.\mathbf{events}$$
   Toda interacción asíncrona emitida por o dirigida a ese Bounded Context fluye a través de este único canal.

3. **Ruteo y Discriminación por `eventType`:**
   En lugar de crear un tópico nuevo por cada acción (lo que generaría una explosión inmanejable de tópicos y particiones en el cluster), **la naturaleza del hecho ocurrido se define en el campo `eventType`** dentro del sobre canónico (`EventEnvelope`).
   - Por ejemplo, en **`llm.events`**, el consumidor discrimina el flujo mirando el `eventType`:
     - `SCORE_CALCULATED`: puntaje y feedback de práctica evaluada.
     - `SCORE_DEFERRED`: evaluación postergada por indisponibilidad de modelo o timeout.
     - `MESSAGE_UNBLOCKED`: mensaje de chat desbloqueado por un docente.
     - `CALIBRATION_SUSPENDED`: alerta de suspensión de calibración del evaluador.
   - En **`notifications.events`**:
     - `ACADEMIC_DATA_EXPIRING`: alerta académica in-app.
     - `STUDENT_AT_HIGH_RISK`: alerta de estudiante en riesgo.
     - `EXPORT_READY`: archivo de reporte listo para descargar.
     - `EMAIL_2FA`, `EMAIL_ACCOUNT_ACTIVATION`: solicitudes de despacho de correo transaccional.

4. **Clave de Partición (`Kafka Key`) y Orden Causal Relativo:**
   Apache Kafka garantiza orden secuencial de entrega **únicamente dentro de una misma partición**. Para garantizar que los eventos sobre una misma entidad de negocio (ej. un alumno o un desafío) se procesen en estricto orden cronológico sin condiciones de carrera, **el emisor debe utilizar el ID del Agregado de Negocio como la Key del mensaje**:
   - Para desafíos / entregas de LLM: `Key = studentId` o `Key = submissionId`.
   - Para notificaciones / usuarios: `Key = studentId` o `Key = userId`.
   - Para cursos: `Key = courseId`.
   - Para contabilidad / pagos: `Key = invoiceId` o `Key = studentId`.

5. **Gobierno Centralizado del Broker:**
   El equipo de **Social y Notificaciones (Tema 11)** es la autoridad de infraestructura que aprovisiona y gobierna el cluster de Kafka (`event-bus/init-topics.sh`). La creación automática de tópicos está deshabilitada en el broker (`auto.create.topics.enable=false`). Ningún equipo puede crear tópicos de forma unilateral.

### Diagrama de Arquitectura de Eventos por Dominio

```mermaid
flowchart TD
    subgraph DominioDesafios["Dominio Desafíos (Tema 03)"]
        D1[Challenges Service]
    end

    subgraph DominioLLM["Dominio Evaluación LLM (Tema 07)"]
        L1[LLM Service]
    end

    subgraph DominioNotificaciones["Dominio Notificaciones y Social (Tema 11)"]
        N1[Notifications Service]
        C1[Chat Service]
    end

    subgraph DominioOtros["Otros Dominios (Cursos, Mercado, Identidad, etc.)"]
        O1[Courses / Market / Identity Services]
    end

    subgraph BrokerKafka["Broker Apache Kafka (Tópicos por Dominio DDD)"]
        T_CHAL["challenges.events\n(Key: studentId)"]
        T_LLM["llm.events\n(Key: studentId / submissionId)"]
        T_NOTIF["notifications.events\n(Key: studentId / userId)"]
        T_CHAT["chat.events\n(Key: roomId / authorId)"]
    end

    D1 -->|"CHALLENGE_COMPLETED"| T_CHAL
    L1 -->|"SCORE_CALCULATED\nMESSAGE_UNBLOCKED"| T_LLM
    O1 -->|"EMAIL_2FA\nACADEMIC_DATA_EXPIRING"| T_NOTIF
    C1 -->|"CHAT_MESSAGE_SENT"| T_CHAT

    T_CHAL -->|"Consumer Group: social-notifications-group"| N1
    T_LLM -->|"Consumer Group: social-notifications-group"| N1
    T_NOTIF -->|"Consumer Group: social-notifications-group"| N1
```

### Justificación Arquitectónica: ¿Por qué Tópicos por Dominio y no por Microservicio o por Acción?

| Enfoque | Formato Tópico | Desventajas que Evitamos |
|---|---|---|
| **Por Microservicio** *(Anti-patrón)* | `tema-07-llm.events`, `tema-11-notifications.events` | Acopla la infraestructura a la topología física de despliegue. Si un servicio se divide en dos o se refactoriza, rompe los tópicos de los consumidores. |
| **Por Acción / EventType** *(Anti-patrón)* | `score.calculated`, `practice.evaluated`, `user.registered` | Explosión de cientos de tópicos en el cluster. Mayor consumo de descriptores de archivos, memoria en zookeeper/kraft, conexiones TCP abiertas y pérdida del orden causal entre eventos de una misma entidad. |
| **Por Dominio DDD** *(Modelo Oficial)* | `<dominio>.events` (`llm.events`, `notifications.events`) | **Alta cohesión, bajo acoplamiento.** Permite orden causal mediante particionado por agregado, gobierno centralizado, escalabilidad predecible y simplicidad operativa. |

### Guía de Alineación para LLM-Service (Tema 07)

Si el equipo de LLM venía utilizando tópicos inventados o desalineados (`practice.events`, `llm.evaluation.results`, `llm.moderation.events`):
1. **Unificar la salida en `llm.events`:** Configurar el `KafkaProducer` para enviar todos sus eventos a `llm.events`.
2. **Sobre Canónico de 6 campos:** Respetar estrictamente `eventId`, `eventType`, `eventVersion: 1`, `timestamp`, `producer` y `payload`.
3. **Diferenciar casos mediante `eventType`:** Usar `SCORE_CALCULATED`, `SCORE_DEFERRED`, `MESSAGE_UNBLOCKED` o `CALIBRATION_SUSPENDED`.
4. **Key de partición:** Utilizar el `studentId` o `submissionId` como clave del mensaje para garantizar el orden cronológico de evaluación del estudiante.

---

## 2. Contrato del Evento (Envelope Canónico)

Todo mensaje publicado en cualquier tópico del broker debe respetar obligatoriamente el sobre estándar de **6 campos**:

```json
{
  "eventId": "123e4567-e89b-12d3-a456-426614174000",
  "eventType": "CHALLENGE_COMPLETED",
  "eventVersion": 1,
  "timestamp": "2026-09-19T23:53:00Z",
  "producer": "tema-03-challenges-service",
  "payload": {}
}
```

| Campo | Obligatorio | Tipo | Función |
|---|:---:|:---:|---|
| `eventId` | **Sí** | `UUID` | Identificador único del evento para **idempotencia**. Si un consumidor recibe un `eventId` ya procesado, confirma el offset y descarta el duplicado. |
| `eventType` | **Sí** | `String` | Nombre del hecho ocurrido en inglés y formato `SCREAMING_SNAKE_CASE` (`CHALLENGE_COMPLETED`, `SCORE_CALCULATED`, `EMAIL_2FA`). |
| `eventVersion` | **Sí** | `Integer` | Versión del contrato del payload. **Estrictamente obligatorio (debe ser `1`)**. Cualquier mensaje recibido sin `eventVersion` o con versión distinta de 1 es rechazado y descartado. |
| `timestamp` | **Sí** | `Instant` | Marca de tiempo UTC en formato ISO-8601 (`YYYY-MM-DDTHH:MM:SSZ`). |
| `producer` | **Sí** | `String` | Identificador del microservicio emisor (`tema-XX-service-name`). |
| `payload` | **Sí** | `Object` / `T` | Cuerpo de datos del evento, tipado según el `eventType`. |

> **Principio de Interoperabilidad y Desacoplamiento:**
> Los mensajes viajan como **texto JSON plano**. No se permite el uso de dependencias JAR compartidas entre equipos ni serializadores propietarios (`JsonSerializer`/`JsonDeserializer` con `spring.json.trusted.packages`) que inyecten nombres de clases privadas del emisor en los headers del mensaje.

---

## 3. Tópicos Oficiales por Dominio en el Broker

Todos los tópicos son aprovisionados con **3 particiones** y factor de replicación 1 (o según el entorno). Cada dominio tiene su tópico principal y su respectivo Dead Letter Topic (`.DLT`):

| Dominio DDD | Tópico General | Dead Letter Topic (DLT) | ¿Qué eventos viajan acá? (ruteo por `eventType`) |
|---|---|---|---|
| **Notificaciones** *(Tema 11)* | `notifications.events` | `notifications.events.DLT` | **Todo lo dirigido a notificaciones:**<br>• Alertas in-app (`ACADEMIC_DATA_EXPIRING`, `STUDENT_AT_HIGH_RISK`, `EXPORT_READY`)<br>• Solicitudes de correo (`EMAIL_2FA`, `EMAIL_ACCOUNT_ACTIVATION`, etc.) |
| **Evaluación LLM / IA** *(Tema 07)* | `llm.events` | `llm.events.DLT` | **Todo lo producido por el LLM:**<br>• Puntajes y rúbricas (`SCORE_CALCULATED`, `SCORE_DEFERRED`)<br>• Moderación pedagógica (`MESSAGE_UNBLOCKED`)<br>• Incidentes del modelo (`CALIBRATION_SUSPENDED`) |
| **Chat** *(Tema 11)* | `chat.events` | `chat.events.DLT` | Mensajes entre usuarios, actividad de canales y salas de chat. |
| **Cursos** *(Tema 02)* | `courses.events` | `courses.events.DLT` | Ciclo de vida de cursos (altas, bajas, archivo, comisiones). |
| **Desafíos** *(Tema 03)* | `challenges.events` | `challenges.events.DLT` | Resultados de resolución de desafíos (`CHALLENGE_COMPLETED`). |
| **Mercado** *(Tema 09)* | `market.events` | `market.events.DLT` | Transacciones, compras, ventas y canjes de ítems. |
| **Sandbox** *(Tema 06)* | `sandbox.events` | `sandbox.events.DLT` | Estados de compilación y ejecución en entornos aislados. |
| **Identidad y Auditoría** *(Tema 01)* | `identity.audit.events` | `identity.audit.events.DLT` | Auditoría de login, sesiones y elevación de permisos. |
| **Administración** *(Tema 12)* | `administration.events` | `administration.events.DLT` | Parámetros globales y configuración del sistema. |
| **Contabilidad / Pagos** | `accounting.events` | `accounting.events.DLT` | Facturación, pagos, liquidaciones y balances (`PAYMENT_CONFIRMED`, `INVOICE_GENERATED`, `PAYMENT_REJECTED`). |

### Infraestructura Interna de Correo (Tema 11)
Para el procesamiento resiliente y tolerancia a fallos del canal de email, el microservicio de notificaciones mantiene internamente carriles de reintento dedicados:
- Carriles de reintento: `mail.events.retry.short`, `mail.events.retry.standard`, `mail.events.retry.quota`.
- Buzón fatal de error: **`mail.events.dlt`** *(en minúscula)*.

### Aliases Transitorios de Migración
Para garantizar retrocompatibilidad durante la transición de los 12 grupos, el broker mantiene activos los tópicos anteriores como alias puente:
- `system.events` $\rightarrow$ migra a `notifications.events`
- `mail.events` $\rightarrow$ migra a `notifications.events`
- `system.moderation.events` $\rightarrow$ migra a `llm.events` / `chat.events`
- `practice.events` y `llm.evaluation.results` $\rightarrow$ migran a `llm.events`

---

## 4. Catálogo Detallado de Payloads por Dominio

A continuación se detalla la estructura esperada del objeto `payload` para los eventos canónicos intercambiados en el sistema:

### 4.1. Dominio Desafíos (`challenges.events`)

#### `CHALLENGE_COMPLETED`
Emitido por el microservicio de desafíos cuando un estudiante completa una consigna.
```json
{
  "studentId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
  "challengeId": "ch-algorithm-01",
  "score": 95,
  "attemptNumber": 2,
  "language": "JAVA"
}
```
* **Campos obligatorios:** `studentId` (`UUID`), `challengeId` (`String`), `score` (`Integer`), `attemptNumber` (`Integer`), `language` (`String`).

---

### 4.2. Dominio Evaluación LLM / IA (`llm.events`)

#### `SCORE_CALCULATED`
Emitido por el LLM tras evaluar la solución o código de un estudiante.
```json
{
  "studentId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
  "submissionId": "550e8400-e29b-41d4-a716-446655440000",
  "challengeId": "ch-algorithm-01",
  "score": 85,
  "feedback": "Excelente manejo de complejidad temporal. Considerar validar casos de borde nulos.",
  "model": "deepseek-coder-v2"
}
```

#### `SCORE_DEFERRED`
Emitido cuando la evaluación automática no pudo resolverse de forma síncrona o transitoria.
```json
{
  "studentId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
  "submissionId": "550e8400-e29b-41d4-a716-446655440000",
  "challengeId": "ch-algorithm-01",
  "reason": "MODEL_RATE_LIMIT",
  "retryScheduled": true
}
```

#### `MESSAGE_UNBLOCKED`
Emitido por el moderador pedagógico cuando un mensaje de chat previamente retenido es aprobado.
```json
{
  "messageId": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
  "channelId": "course-101-general",
  "moderatorId": "11111111-2222-3333-4444-555555555555",
  "reason": "FALSE_POSITIVE"
}
```

---

### 4.3. Dominio Notificaciones (`notifications.events`)

#### A. Notificaciones In-App
Para cualquier notificación in-app, el payload **debe incluir obligatoriamente el campo `"studentId"` con formato `UUID`**, que identifica al usuario receptor de la notificación en el sistema:

* **`ACADEMIC_DATA_EXPIRING`:**
  ```json
  {
    "studentId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
    "courseId": "cs-algo-2026",
    "expirationDate": "2026-10-15T23:59:59Z",
    "details": "Tu acceso al entorno de prácticas vence en 7 días."
  }
  ```

* **`STUDENT_AT_HIGH_RISK`:**
  ```json
  {
    "studentId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
    "courseId": "cs-algo-2026",
    "riskScore": 0.87,
    "recommendedAction": "Contactar al tutor académico de la comisión."
  }
  ```

* **`EXPORT_READY`:**
  ```json
  {
    "studentId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
    "fileUrl": "https://storage.tup.local/exports/report-20260927.csv",
    "exportType": "CSV",
    "expiresAt": "2026-09-28T14:00:00Z"
  }
  ```

#### B. Solicitudes de Email Transaccional
Las solicitudes de correo transaccional requieren un objeto con la dirección de correo (`to`) y el mapa de sustitución de variables para la plantilla HTML (`variables`):

```json
{
  "to": "estudiante@alumnos.frc.utn.edu.ar",
  "variables": {}
}
```

Variables obligatorias según el `eventType`:

| `eventType` | Plantilla | Variables requeridas en `payload.variables` | Política Retry |
|---|---|---|:---:|
| `EMAIL_2FA` | `code-2fa.html` | `firstNames` (String), `code` (String, ej. `"481920"`) | `SHORT` |
| `EMAIL_ACCOUNT_ACTIVATION` | `account-activation.html` | `firstNames` (String), `enlace` (URL de activación) | `STANDARD` |
| `EMAIL_RESET_PASSWORD` | `reset-password.html` | `firstNames` (String), `enlace` (URL de reseteo) | `STANDARD` |
| `EMAIL_WHITELIST_REQUEST_PENDING` | `whitelist-request-pending.html` | `firstNames` (String), `accountStatus` (String) | `STANDARD` |
| `EMAIL_WHITELIST_REQUEST_RESOLVED` | `whitelist-request-resolved.html` | `firstNames` (String) | `STANDARD` |
| `EMAIL_BREAKGLASS_ALERT` | `breakglass-alert.html` | `firstNames` (String) | `SHORT` |

---

### 4.4. Dominio Chat (`chat.events`)

#### `CHAT_MESSAGE_SENT`
Emitido ante cada mensaje publicado en una sala o canal de chat.
```json
{
  "messageId": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
  "roomId": "e280802e-744e-4f05-8025-a136bfbca909",
  "authorId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
  "body": "Hola grupo, ¿alguien pudo resolver el ejercicio 3?",
  "sentAt": "2026-09-27T14:10:00Z"
}
```

---

### 4.5. Dominio Contabilidad / Pagos (`accounting.events`)

#### `PAYMENT_CONFIRMED`
Emitido cuando un pago de arancel, suscripción o ítem es acreditado exitosamente.
```json
{
  "paymentId": "pay-99281-a",
  "invoiceId": "inv-2026-00129",
  "studentId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
  "amount": 15000.50,
  "currency": "ARS",
  "paymentMethod": "MERCADO_PAGO",
  "status": "APPROVED",
  "paidAt": "2026-09-27T14:15:00Z"
}
```

#### `INVOICE_GENERATED`
Emitido ante la generación de un comprobante o factura electrónica.
```json
{
  "invoiceId": "inv-2026-00129",
  "studentId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
  "totalAmount": 15000.50,
  "currency": "ARS",
  "dueDate": "2026-10-10T23:59:59Z",
  "downloadUrl": "https://storage.tup.local/invoices/inv-2026-00129.pdf"
}
```

---

## 5. Implementación del Envelope en Java 21

```java
package com.utn.socialnotifications.shared.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        Integer eventVersion,
        Instant timestamp,
        String producer,
        T payload
) {
    public static <T> EventEnvelope<T> create(final String eventType, final String producer, final T payload) {
        return new EventEnvelope<>(UUID.randomUUID(), eventType, 1, Instant.now(), producer, payload);
    }
}
```

---

## 6. Implementación del Emisor (Producer)

### Configuración en `application.yml`

Los eventos se publican como texto JSON plano utilizando `StringSerializer`:

```yaml
spring:
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP_SERVERS:localhost:9094}
    producer:
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.apache.kafka.common.serialization.StringSerializer
```

### Publicación Tipada

```java
@Service
public class ChallengeEventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public ChallengeEventPublisher(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    public void publishChallengeCompleted(String studentId, String challengeId, int score) throws JsonProcessingException {
        ChallengeCompletedPayload payload = new ChallengeCompletedPayload(studentId, challengeId, score, 1, "JAVA");
        EventEnvelope<ChallengeCompletedPayload> envelope = EventEnvelope.create(
                "CHALLENGE_COMPLETED",
                "tema-03-challenges-service",
                payload
        );

        String json = objectMapper.writeValueAsString(envelope);
        // Key = studentId (id del agregado de negocio) para garantizar ordenamiento por partición
        kafkaTemplate.send("challenges.events", studentId, json);
    }
}
```

---

## 7. Implementación del Receptor (Consumer)

### Configuración de Consumer

Cada microservicio debe utilizar su propio `group-id` único para no colisionar en los offsets:

```yaml
spring:
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP_SERVERS:localhost:9094}
    consumer:
      group-id: social-notifications-group # Único por microservicio
      auto-offset-reset: earliest
      enable-auto-commit: false
      key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
      value-deserializer: org.apache.kafka.common.serialization.StringDeserializer
    listener:
      ack-mode: manual
```

### Consumer Multitópico con Confirmación Manual (`Acknowledgment`)

Implementación representativa del receptor en `SystemEventsListener`:

```java
@Component
public class SystemEventsListener {

    private static final Set<String> SYSTEM_NOTIFICATIONS_ALLOWED = Set.of(
            "ACADEMIC_DATA_EXPIRING",
            "STUDENT_AT_HIGH_RISK",
            "EXPORT_READY"
    );

    private static final Set<String> CHALLENGES_ALLOWED = Set.of("CHALLENGE_COMPLETED");

    private final NotificationService notificationService;

    public SystemEventsListener(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    /**
     * Consume eventos del dominio de Desafíos (Tema 03).
     */
    @KafkaListener(topics = "challenges.events", groupId = "social-notifications-group")
    public void onChallengeResults(EventEnvelope<?> event, Acknowledgment acknowledgment) {
        notificationService.processEvent(event, acknowledgment, CHALLENGES_ALLOWED);
    }

    /**
     * Consume eventos del dominio de Notificaciones (alertas de sistema e integración).
     */
    @KafkaListener(topics = "notifications.events", groupId = "social-notifications-group")
    public void onSystemNotifications(EventEnvelope<?> event, Acknowledgment acknowledgment) {
        notificationService.processEvent(event, acknowledgment, SYSTEM_NOTIFICATIONS_ALLOWED);
    }
}
```

---

## 8. Resiliencia, Retries y Dead Letter Topics (DLT)

1. **Reintentos en memoria:** Ante fallas transitorias de procesamiento (e.g. timeout de base de datos), el consumidor reintenta hasta **3 veces** con un intervalo fijo de **2000 ms** (`FixedBackOff`).
2. **Derivación a DLT:** Si se agotan los reintentos, el mensaje es derivado a su Dead Letter Topic mediante un `DeadLetterPublishingRecoverer`:
   - Regla general: `<dominio>.events.DLT` (ej. `notifications.events.DLT`, `llm.events.DLT`).
   - Excepción de correo: fallas fatales de email caen en el buzón **`mail.events.dlt`** (en minúsculas).
3. **Idempotencia:** Si un mensaje ya fue procesado con anterioridad (mismo `eventId`), se realiza el ACK inmediato para confirmar el offset sin reejecutar la lógica de negocio.

---

## 9. Checklist de Integración para los 12 Grupos (SkillHub Ready)

Antes de conectar tu microservicio al bus de eventos compartido en staging/producción, verifica el siguiente checklist:

- [ ] **Sobre de 6 campos:** El JSON contiene exactamente `eventId`, `eventType`, `eventVersion`, `timestamp`, `producer` y `payload`.
- [ ] **`eventVersion` obligatorio:** El valor es `1` (`Integer`). Mensajes sin versión o con versión distinta de 1 serán descartados.
- [ ] **`eventType` canónico:** Escrito en inglés y en formato `SCREAMING_SNAKE_CASE`.
- [ ] **Tópico de Dominio Oficial:** Publicas en `<dominio>.events` según la tabla oficial (no se crean tópicos por microservicio ni por caso de uso).
- [ ] **Key del Mensaje Kafka:** La clave de partición es el ID del agregado de negocio (`studentId`, `userId`, `courseId`).
- [ ] **Consumer Group Propio:** Tu `group-id` identifica a tu equipo (`tema-XX-service-group`) y nunca reutiliza el de otro grupo.
- [ ] **Texto JSON Plano:** Se utiliza `StringSerializer` y `StringDeserializer`. No se inyectan clases Java en los headers.

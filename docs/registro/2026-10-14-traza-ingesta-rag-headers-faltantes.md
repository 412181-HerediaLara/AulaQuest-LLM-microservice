# Traza E2E de ingesta RAG: `COURSE_MATERIAL_PUBLISHED` rechazado por falta de headers

- **Fecha:** 2026-10-14
- **Servicio observado:** `llm-service` (Tema 07) — imagen `iwachito/llm-service:v10`, perfil `dev`
- **Host:** `mk-luisao-02` (servidor de plataforma, broker compartido `event-bus`)
- **Cohorte de prueba:** `0b72e02a-ab4c-41d8-bf86-b8cab76aaf22`
- **Método:** diagnóstico **solo lectura** (`docker inspect/logs/exec`, `kafka-console-consumer` sin grupo, `psql` con `SELECT`). Sin reinicios, sin escritura en BD/Kafka, sin cambios de configuración.

## 0. Contexto de la prueba

Se subieron PDFs desde la interfaz docente de AulaQuest:

- cohorte: `0b72e02a-ab4c-41d8-bf86-b8cab76aaf22`
- sección: `ee2ed396-8e94-4e3c-bd77-cb8fd6898051`

Se hizo una **segunda subida** (`ASO U1.pdf`) para reconfirmar el comportamiento. El resultado fue el mismo en ambas corridas.

## 1. Resumen ejecutivo

Al subir un PDF, **Cursos SÍ publica** `COURSE_MATERIAL_PUBLISHED` en `courses.events`, con payload correcto y URL prefirmada de Garage válida. Sin embargo, llm-service **rechaza el evento** porque el productor **no adjunta los headers Kafka obligatorios** `traceparent` y `X-Request-Id` (contratos-kafka v2 §9). El evento termina en `llm.event_dead_letter` **antes** de encolar cualquier trabajo.

Consecuencia: **nunca** se descarga el archivo de Garage, **nunca** se generan embeddings y **nunca** se almacena nada. La cadena aguas abajo (descarga → hash → extracción → chunking → embeddings → pgvector → `MATERIAL_INDEXED`) está sana y configurada, pero no se ejecuta porque el evento no pasa la puerta.

## 2. Estado por salto de la cadena

| # | Salto | ¿Ocurrió? | Evidencia |
|---|---|---|---|
| 1 | Cursos publica el evento | ✅ Sí | `courses.events`, tipo `COURSE_MATERIAL_PUBLISHED`, cohort `0b72e02a…` (ver §3.1) |
| 2 | llm-service suscripto | ✅ Sí | Logs: `tema-07-llm-service-group: partitions assigned: [courses.events-0,1,2]` |
| 3 | Precondiciones de servicio | ✅ OK | `LLM_KAFKA_ENABLED=true`, `KAFKA_BOOTSTRAP=tpi-plataforma…:9092`, `LLM_RAG_PRESIGNED_ALLOWED_HOSTS=tpi-plataforma.tail767776.ts.net:3900` |
| 4 | Validación de envelope + headers | ❌ **Rechazado** | `llm.event_dead_letter` ids **9–12** (cohort `0b72e02a…`), motivo: *"header traceparent ausente o no es un W3C Trace Context válido"* |
| 5 | Encolado del job de ingesta | ❌ No | `llm.rag_ingestion_jobs` → **0 filas** |
| 6 | Descarga del archivo de Garage | ❌ No | Ningún job dispara `PresignedObjectDownloadAdapter` |
| 7 | Embedding + almacenamiento | ❌ No | `llm.rag_documents` → **0 filas**; sin filas en `llm.rag_chunks` |

## 3. Evidencia dura

### 3.1 Los eventos de material salen sin headers

`kafka-console-consumer --property print.headers=true` sobre `courses.events` (`--from-beginning`) muestra **`NO_HEADERS`** en **todos** los `COURSE_MATERIAL_PUBLISHED` presentes (cohortes históricas `c1d0e5a2…`/`14c280e7…` + la cohorte de prueba `0b72e02a…`).

Eventos de material de la cohorte de prueba (ambas corridas):

| event_id | timestamp | material_id | headers |
|---|---|---|---|
| `7f256027-abbf-48bd-a972-9c2fc9a99152` | 2026-10-14T07:54:23Z | `cf84a486-7069-4b08-b96b-4bcb10abdc07` | **NO_HEADERS** |
| `b150a180-d9a4-46b6-99ba-ae48c79254a0` | 2026-10-14T07:58:51Z | `4d7d805f-5bd0-4fcc-ba1f-9e84ef251fd4` | **NO_HEADERS** |
| `17870ec9-dbea-48a9-9735-941a0b89e310` | 2026-10-14T08:00:40Z | `0d5220dc-4919-4742-9f1a-3b73f3dfb26a` | **NO_HEADERS** |

Los tres son `ASO U1.pdf`, `application/pdf`, `size_bytes=1694597`, `version=1`. Cada subida crea un `material_id`/`event_id` nuevos.

### 3.2 Todos los materiales van al Dead Letter

```
 id | source_topic   | message_key                          | reason                                                        | received_at
----+----------------+--------------------------------------+---------------------------------------------------------------+-----------------------------
 12 | courses.events | 0b72e02a-ab4c-41d8-bf86-b8cab76aaf22 | header traceparent ausente o no es un W3C Trace Context válido | 2026-10-14 08:00:40.187428+00
 11 | courses.events | 0b72e02a-ab4c-41d8-bf86-b8cab76aaf22 | header traceparent ausente o no es un W3C Trace Context válido | 2026-10-14 08:00:29.819960+00
 10 | courses.events | 0b72e02a-ab4c-41d8-bf86-b8cab76aaf22 | header traceparent ausente o no es un W3C Trace Context válido | 2026-10-14 07:58:51.988423+00
  9 | courses.events | 0b72e02a-ab4c-41d8-bf86-b8cab76aaf22 | header traceparent ausente o no es un W3C Trace Context válido | 2026-10-14 07:54:23.926598+00
  8 | courses.events | 14c280e7-e20c-4bdb-bbd5-8e48d6d926b5 | header traceparent ausente o no es un W3C Trace Context válido | 2026-10-13 02:56:17.651401+00
  7 | courses.events | 14c280e7-e20c-4bdb-bbd5-8e48d6d926b5 | header traceparent ausente o no es un W3C Trace Context válido | 2026-10-13 02:54:26.508729+00
  6 | courses.events | 14c280e7-e20c-4bdb-bbd5-8e48d6d926b5 | header traceparent ausente o no es un W3C Trace Context válido | 2026-10-13 02:49:14.282628+00
  5 | courses.events | c1d0e5a2-4f6b-4c8d-9a1e-2b3c4d5e6f70 | header traceparent ausente o no es un W3C Trace Context válido | 2026-10-12 23:38:50.959187+00
```

Log del servicio (live):

```
2026-10-14T07:54:23.926Z WARN DeadLetterPublisher: Evento enviado a dead-letter
  [topic=courses.events, reason=header traceparent ausente o no es un W3C Trace Context válido]
2026-10-14T07:58:51.985Z WARN DeadLetterPublisher: Evento enviado a dead-letter [...]
2026-10-14T08:00:29.819Z WARN DeadLetterPublisher: Evento enviado a dead-letter [...]
2026-10-14T08:00:40.187Z WARN DeadLetterPublisher: Evento enviado a dead-letter [...]
```

### 3.3 El contenido del evento es válido; el host del URI coincide con la allowlist

- Envelope correcto: `event_id` UUID, `event_version: 1`, `timestamp` ISO-8601 UTC, `producer: tema-02-cursos-matricula`.
- Payload correcto: `content_hash.algorithm=SHA-256`, `size_bytes`, `media_type=application/pdf`.
- `object.uri` → host `http://tpi-plataforma.tail767776.ts.net:3900`, **idéntico** a `LLM_RAG_PRESIGNED_ALLOWED_HOSTS`. No hay bloqueo por allowlist.

### 3.4 El grupo consumidor está al día (no es problema de lag)

```
GROUP                     TOPIC           PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
tema-07-llm-service-group courses.events  0/1/2      ...             ...             0
```

### 3.5 Estado de la base propia del servicio

```
kafka_consumed_events:  ATTEMPT_CLOSED = 32   (ningún COURSE_MATERIAL_PUBLISHED reservado)
rag_ingestion_jobs:     0 filas
rag_documents:          0 filas
```

## 4. Causa raíz

`app/.../messaging/kafka/consumer/EnvelopeValidation.java:41-48`, invocado por `CourseMaterialListener.onMessage` **antes** de reservar el `event_id` y encolar:

```java
if (!TraceContext.isValidTraceparent(traceparent)) {
  return "header traceparent ausente o no es un W3C Trace Context válido";
}
if (!TraceContext.isValidRequestId(requestId)) {
  return "header X-Request-Id ausente, vacío o de más de ...";
}
```

`contratos-kafka v2 §9` declara `traceparent` (W3C) y `X-Request-Id` como headers **obligatorios** del productor. El productor de Cursos no los está enviando → todo `COURSE_MATERIAL_PUBLISHED` se descarta.

## 5. Reparto de responsabilidades

### 5.1 Qué tiene que arreglar **Tema 02 (Cursos)** — bloqueante

1. **Adjuntar los headers Kafka obligatorios** `traceparent` (W3C Trace Context válido) y `X-Request-Id` en los eventos de dominio, como mínimo en `COURSE_MATERIAL_PUBLISHED` (y por consistencia, en los demás). Hoy salen `NO_HEADERS`.
2. **Publicar con outbox y reintento** conservando el `event_id` y los headers (contrato de plataforma). Verificar que el outbox de Cursos propague estos headers al despachar.
3. **Revisar qué tipos de material publica.** Existe un evento con `media_type=text/csv` (`participantes-*.csv`). Cursos debería **no publicar como material indexable** lo que no sea PDF de estudio (o acordar con Tema 07 la lista de tipos soportados).
4. **Re-publicar** los materiales afectados una vez corregido el productor (llm-service no reprocesa el DLQ por sí solo).

### 5.2 Qué tenemos que resolver/decidir en **Tema 07 (llm-service)**

1. **Política ante headers ausentes (decisión de contrato).** Hoy el evento se pierde por completo. Evaluar si, manteniendo la validación estricta del *envelope*, los headers de correlación deben ser **bloqueantes** o bien **best-effort** (generar `traceparent`/`requestId` internos y conservar el evento). Cambia el contrato → requiere aprobación, no se toca unilateralmente.
2. **Punto ciego de observabilidad.** Un evento material rechazado **antes** del encolado no crea job, por lo que las alertas basadas en jobs terminales/outbox (`RagMaterialResultMissing`, `RagMaterialResultOutboxDelayed`) **no lo detectan**. Conviene una métrica/alerta sobre las filas de `event_dead_letter` cuyo `source_topic=courses.events` y `reason` refiere a headers de material.
3. **Sin replay del DLQ.** `llm.event_dead_letter` es *append-only* y no hay endpoint de reproceso; `POST /api/llm/rag/jobs/{id}/retry` solo aplica a jobs `FAILED` y acá no hay job. Evaluar un mecanismo de reproceso para eventos de material válidos que solo fallaron por headers.
4. **Alinear tipos soportados.** Hoy el listener solo acepta `application/pdf`; definir con Cursos si CSV/otros quedan fuera de índice (y devolver el rechazo adecuado).

## 6. Cómo validar cuando Cursos corrija los headers

Repetir la traza (solo lectura) sobre una nueva subida y confirmar:

1. `kafka-console-consumer --property print.headers=true` sobre `courses.events` muestra `traceparent` + `X-Request-Id` en el `COURSE_MATERIAL_PUBLISHED`.
2. `llm.kafka_consumed_events` registra el nuevo `event_type=COURSE_MATERIAL_PUBLISHED`.
3. `llm.rag_ingestion_jobs` tiene una fila `QUEUED → RUNNING → SUCCEEDED`.
4. `llm.rag_documents` y `llm.rag_chunks` tienen filas; medir `count(*) filter (where embedding is null)`.
5. `llm.event_outbox` publica `MATERIAL_INDEXED` (o `MATERIAL_INDEXING_FAILED`).
6. `llm.event_dead_letter` **no** suma una fila nueva para esa cohorte.

## 7. Anexo — comandos read-only usados

```bash
# Precondiciones
docker inspect llm-service --format '{{.Config.Image}} {{.State.StartedAt}}'
docker exec llm-service env | grep -E 'LLM_KAFKA_ENABLED|KAFKA_BOOTSTRAP|LLM_RAG_PRESIGNED_ALLOWED_HOSTS'

# Suscripción y lag (sin commitear offsets)
docker logs llm-service 2>&1 | grep -iE 'courses.events|partitions assigned'
docker exec event-bus /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server localhost:29092 --describe --group tema-07-llm-service-group

# Contenido del tópico + headers (read-only, sin grupo)
docker exec event-bus /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:29092 --topic courses.events --from-beginning \
  --timeout-ms 12000 --property print.headers=true

# Base propia del servicio (solo SELECT)
docker exec tpi-llm-postgres psql -U llm -d llm -c \
"select event_type,count(*) from llm.kafka_consumed_events group by 1;"
docker exec tpi-llm-postgres psql -U llm -d llm -c \
"select id,course_cohort_id,content_id,version,state,attempts,left(last_error,60) from llm.rag_ingestion_jobs order by updated_at desc limit 20;"
docker exec tpi-llm-postgres psql -U llm -d llm -c \
"select id,source_topic,message_key,left(reason,72),received_at from llm.event_dead_letter order by received_at desc limit 10;"
```

> Nota: la URL prefirmada de `object.uri` es un secreto; en este reporte solo se registra su **host**, nunca la firma.

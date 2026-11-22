# Adenda BORRADOR — Ingesta de material del curso por referencia autorizada (Tema 07 ↔ Tema 02)

> **Estado: BORRADOR para la reunión con Tema 02. No es contrato.** No modifica el
> [OpenAPI](../llm-service.openapi.yaml) (v2.0.0) ni el [AsyncAPI](../llm-service.asyncapi.yaml)
> publicados, ni el [contrato consolidado con Tema 02](tema-02-cursos-y-matricula.md). Todo lo
> marcado **(a confirmar con Tema 02)** es una propuesta de Tema 07. Cuando se acuerde, se pasa a
> los schemas ejecutables el mismo día (§8 del contrato consolidado) y este archivo se archiva.
>
> - **Fecha:** 2026-10-01
> - **Origen:** Taiga #3965, HU #3964 (LLM-EP09-H05, "Indexar material recibido por referencia
>   autorizada del servicio de cursos").
> - **Decide:** sesión de integración Tema 07 ↔ Tema 02 (+ plataforma para el bucket compartido).

## 0. Por qué hace falta esta adenda

| Hecho | Fuente |
|---|---|
| La épica prohíbe binarios en nuestra base: el archivo es de quien lo recibe (Tema 02) y Tema 07 guarda **referencia + hash** ("opción A"). | [12 — Almacenamiento e ingesta §4](../../03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md#4-minio--tu-idea-y-cuándo-se-justifica); backlog S15 ("sin binarios en Postgres; hashes y referencias autorizadas") |
| Hoy la ingesta es una **subida multipart directa** (`POST /api/llm/rag/documents`) que guarda el PDF completo en `rag_documents.pdf_bytes` (`BYTEA`): simplificación deliberada de S14. | [Estado EP-09, hueco 3](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/README.md) |
| El endpoint de ingesta **no está en el contrato v1 vigente** con Tema 02; solo existía en el contrato de seis endpoints, ya retirado. | [Pendientes Tema 02](../../07-planificacion-y-trabajo-equipo/11-equipos/tema-02-cursos-y-matricula/pendientes.md) |
| Sigue abierta **B-7**: ¿el material cuelga del template o de la cohorte? Tema 07 recomienda el template, pero no está confirmado. | [02 — Decisiones B-7](../../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md) |
| Ninguna operación `/rag/**` figura hoy en el OpenAPI publicado, ni siquiera la subida multipart que ya existe en el código. | `llm-service.openapi.yaml` v2.0.0 |

## 1. Principios que no se negocian (reglas de plataforma)

1. **Sin HTTP directo entre microservicios.** Todo flujo síncrono pasa por el API Gateway; lo
   asíncrono, por el bus Kafka de plataforma ([contratos-kafka](../../../.skill-hub/contratos-kafka.md)).
2. **El archivo es de Tema 02.** Tema 07 lo lee para extraer, chunkear e indexar, pero **no guarda
   copia**: persiste la referencia, el hash y los chunks.
3. **Ingesta asíncrona.** Extraer, vectorizar e indexar un PDF puede tardar más que el corte de 3 s
   del Gateway: ninguna de las dos alternativas hace esperar a Tema 02.
4. **Idempotencia y deduplicación.** Reenviar el mismo pedido o el mismo evento no indexa dos veces.
5. **Correlación obligatoria:** `traceparent` (W3C) y `X-Request-Id` en headers HTTP o Kafka,
   nunca dentro del payload.
6. **Aislamiento por cohorte/template:** cada chunk lleva la clave de partición (ver B-7 en §2).

## 2. Qué describe un material (campos propuestos, comunes a A y B)

Todos los campos están **(a confirmar con Tema 02)**: nombres, tipos y obligatoriedad.

| Campo | Tipo | Oblig. | Para qué lo usa Tema 07 |
|---|---|---|---|
| `material_id` | UUID | Sí | Identidad estable del material en Tema 02; clave de deduplicación junto con `version`. |
| `version` | entero ≥ 1, creciente | Sí | Una versión mayor **reemplaza** el índice de la anterior; una menor o igual a la indexada se ignora. |
| `object.bucket` + `object.key` | string | Sí (o `object.uri`) | Referencia al objeto en el almacenamiento compartido (MinIO/S3). Ver P-1 a P-3. |
| `object.uri` | string (URI) | Alternativa | Si Tema 02 prefiere entregar una URI (p. ej. prefirmada con vencimiento) en lugar de bucket+key. |
| `object.versionId` | string | No | Versión del objeto en el bucket, si está versionado: asegura que leemos exactamente lo publicado. |
| `content_hash.algorithm` | `SHA-256` | Sí | Algoritmo del hash. |
| `content_hash.value` | hex (64) | Sí | Verificamos el archivo descargado contra este valor; distinto → `HASH_MISMATCH` y no se indexa. También detecta re-publicaciones sin cambios. |
| `size_bytes` | entero | Sí | Rechazo temprano si supera el tope (§7). |
| `media_type` | string | Sí | **Cerrado en el contrato v1.3.0 (2026-10-15):** enum de 12 tipos (PDF, Office, CSV, TXT, PNG, JPG, WEBP); se valida la firma del tipo declarado. T02-7 resuelto. |
| `file_name` | string | Sí | Se muestra en las citas ("Fuente: … Pág. …"). |
| `courseTemplateId` | UUID | **B-7** | Clave si el material cuelga del template (recomendación de Tema 07). |
| `course_cohort_id` | UUID | **B-7** | Clave si el material cuelga de la cohorte, o material específico de una cohorte. |
| `unit` / `topic` | string | No (recomendado) | Habilita el retrieval por cobertura del generador (doc 12 §12: "el campo que más duele si falta"). |
| `visibility` | `STUDENT` \| `TEACHER` | Sí (fuera del contrato v1.3.0: queda interno de Tema 07) | Las soluciones **no** se indexan junto con la teoría: material `TEACHER` nunca llega al tutor del alumno (doc 12 §12). |
| `language` | ISO 639-1 | No | RF-NFR-08; default `es`. |
| `ownership.uploadedBy` | UUID | Sí | Docente que publicó el material (auditoría). |
| `ownership.ownerService` | string | Sí | `courses-service` (o el `producer` del evento). |
| `published_at` | date-time ISO-8601 UTC | Sí | Orden y auditoría. |

> **B-7, pregunta explícita (T02-1):** ¿el material cuelga del **template** (se reutiliza entre
> cohortes) o de la **cohorte**? Propuesta de Tema 07: del template, con `course_cohort_id` opcional
> para material propio de una cohorte; cada chunk lleva las dos claves. Mientras no se confirme,
> **no se define el esquema** del lado de Tema 07.

## 3. Alternativa A — HTTP vía API Gateway → `202 Accepted` + `jobId`

Tema 02 avisa que hay material nuevo con una llamada **a través del Gateway**; Tema 07 responde de
inmediato y procesa en segundo plano.

**`POST /api/llm/rag/material-ingestions`** (ruta a confirmar con Tema 02)

| Elemento | Propuesta |
|---|---|
| Autenticación | JWT M2M `client_credentials`, `audience: llm-service`, servicio confiable `courses-service`, scope **`llm.rag.ingest`** (nuevo, a confirmar con Tema 02 y Tema 01). |
| Headers | `Authorization`, `Idempotency-Key` (UUID), `traceparent`, `X-Request-Id`. |
| Body | Los campos de §2. |
| Respuesta | **`202 Accepted`** `{ "jobId", "state": "QUEUED", "material_id", "version" }` + header `Location: /api/llm/rag/material-ingestions/{jobId}`. |
| Idempotencia | Misma `Idempotency-Key` + mismo body → mismo `jobId`. Misma clave + body distinto → `422`. Mismo `material_id` + `version` + `content_hash` ya indexado → `202` con el `jobId` existente (deduplicación por contenido). |

**`GET /api/llm/rag/material-ingestions/{jobId}`** → `{ jobId, state, material_id, version,
chunk_count?, failure_reason?, updated_at }`, con `state`: `QUEUED | RUNNING | INDEXED | FAILED |
SUPERSEDED`.

`failure_reason` (códigos estables, a confirmar): `OBJECT_NOT_FOUND`, `OBJECT_ACCESS_DENIED`,
`HASH_MISMATCH`, `SIZE_LIMIT_EXCEEDED`, `UNSUPPORTED_MEDIA_TYPE`, `INVALID_PDF`,
`EMBEDDING_UNAVAILABLE`, `QUALITY_CHECK_FAILED` (doc 12 §11).

**Errores síncronos** (RFC 7807 `application/problem+json`, siempre con `request_id`):

| Código | Cuándo |
|---|---|
| `400` | Falta `Idempotency-Key` o el body no es JSON válido. |
| `401` | Sin identidad autenticada. |
| `403` | Servicio o scope incorrecto. |
| `404` | `jobId` inexistente o no visible para el llamador. |
| `409` | La misma `Idempotency-Key` todavía está en curso. |
| `413` | `size_bytes` declarado supera el tope (§7). |
| `415` | `media_type` no soportado. |
| `422` | Body inválido (campos faltantes, UUID mal formados, `version` < 1) o clave reutilizada con otro body. |
| `503` | Tema 07 no puede encolar el trabajo; reintentar con la misma `Idempotency-Key`. |

Los fallos **posteriores** al `202` (hash distinto, objeto inexistente, PDF corrupto) no son errores
HTTP: dejan el job en `FAILED` con `failure_reason`. ¿Cómo se entera Tema 02? Ver T02-5.

## 4. Alternativa B — Evento Kafka "material publicado"

Tema 02 publica un evento en **su** tópico de dominio; Tema 07 lo consume.

| Elemento | Propuesta |
|---|---|
| Tópico | `courses.events` (dominio Cursos en contratos-kafka; ya existe en el broker compartido). |
| `event_type` | **`COURSE_MATERIAL_PUBLISHED`** (nombre a confirmar con Tema 02). |
| Envelope | Los seis campos de plataforma: `event_id` (UUID), `event_type`, `event_version: 1`, `timestamp` (ISO-8601 UTC), `producer` (`tema-02-courses-service`, a confirmar), `payload` = campos de §2. JSON plano. |
| Headers Kafka | `eventId`, `eventType`, `traceparent`, `X-Request-Id` (obligatorios, como en `ATTEMPT_CLOSED`). |
| Key | contratos-kafka fija `Key = course_id` para Cursos: conserva el orden de versiones dentro del curso. ¿Usan `courseTemplateId` o `course_cohort_id` como `course_id`? Depende de B-7 (T02-1). |
| Del lado de Tema 02 | Publicación con **outbox** (reintento con el mismo `event_id`). A confirmar que lo tienen (T02-6). |
| Del lado de Tema 07 | Mismo patrón ya probado con `ATTEMPT_CLOSED`: filtra por `event_type`, **deduplica por `event_id`** (tabla `kafka_consumed_events`, V36), valida envelope y headers **antes** de reservar el `event_id` y manda lo inválido a `event_dead_letter` sin bloquear la partición. Además deduplica por `material_id` + `version` + `content_hash`. |

**Resultado hacia Tema 02** (ambas alternativas pueden usarlo): Tema 07 publicaría en `llm.events`
`MATERIAL_INDEXED` y `MATERIAL_INDEXING_FAILED` (payload `material_id`, `version`, `chunk_count` o
`failure_reason`; key `material_id`). **Propuesto, no implementado**; solo si Tema 02 lo necesita
(T02-5).

## 5. Comparación para que elija Tema 02

| Criterio | A — HTTP + `202` | B — Evento Kafka |
|---|---|---|
| Acoplamiento | Tema 02 conoce una ruta y un scope de Tema 07. | Tema 02 publica sin conocer al consumidor. |
| Esfuerzo de Tema 02 | Cliente HTTP M2M + reintentos + (opcional) polling del job. | Productor con outbox en `courses.events` (que ya deberían tener para `COURSE_ARCHIVED`). |
| Esfuerzo de Tema 07 | Endpoint nuevo + tabla de jobs + scope nuevo. | Consumidor nuevo sobre infraestructura ya probada (dedup, DLQ, correlación). |
| Visibilidad del resultado | `GET` del job (inmediata). | Requiere el evento de resultado en `llm.events`, o consultar. |
| Reintentos y caídas | Si Tema 07 está caído, Tema 02 reintenta (`503`). | El broker retiene el evento; Tema 07 lo procesa al volver. |
| Orden de versiones | Lo resuelve `version` en Tema 07. | Key por curso + `version`. |

**Preferencia de Tema 07 (no decisión):** **B**, porque `courses.events` ya existe, Tema 02 igual
necesita un productor para `COURSE_ARCHIVED` y el consumidor reutiliza el patrón ya probado en el
broker compartido. **A** queda como alternativa si Tema 02 no va a tener productor Kafka a tiempo.

## 6. Retiro, nueva versión y curso archivado (sección aparte)

| Situación | Disparador propuesto | Efecto en Tema 07 |
|---|---|---|
| Nueva versión del material | `COURSE_MATERIAL_PUBLISHED` (o `POST`) con `version` mayor | Indexa la nueva y retira la anterior de la búsqueda **sin borrar** su historial (demo S16: "nueva versión sustituye resultados"). |
| Material retirado por el docente | **`COURSE_MATERIAL_RETIRED`** `{materialId, version?, retired_by, retiredAt}` (a confirmar), o `DELETE /api/llm/rag/material-ingestions/...` en la alternativa A | Retiro lógico: deja de participar de la búsqueda y conserva fila y chunks para auditoría (hoy `RagDocumentRepository.deactivate()`, sin `DELETE`). |
| Cohorte archivada | `COURSE_ARCHIVED` (payload **confirmado**, ver §6.1; consumido por llm-service) | Cancela las ingestas pendientes de esa cohorte y retira su material. Si el material cuelga del **template** (B-7), archivar una cohorte **no** retira el material del template: solo lo hace el retiro explícito. A confirmar (T02-8). |

### 6.1 Payload de `COURSE_ARCHIVED` (confirmado, #3985)

`COURSE_ARCHIVED` viaja en `courses.events`. Tema 07 lo consume con
(`RagMaterialRetirementService.retireCourse`): descarta los trabajos de ingesta abiertos de la
cohorte (`QUEUED`, `RUNNING` y `FAILED`), retira cada versión no retirada y deja la transición en la
auditoría append-only (`llm.rag_version_transitions`). **Payload confirmado con Tema 02 (2026-10-12)
e implementado por llm-service.** Los campos van en snake_case, como el resto de los eventos de
material:

| Campo | Tipo | Obligatorio | Para qué lo usa Tema 07 |
|---|---|---:|---|
| `course_cohort_id` | UUID | Sí | Cohorte cuyo material se retira. También es la key del mensaje. |
| `course_id` | UUID | No | Trazabilidad del curso académico. |
| `archived_at` | date-time ISO-8601 | Sí | Instante del archivo; queda en los logs del retiro. |
| `archived_by` | UUID | No | Usuario que archivó; si viene, es el actor de la auditoría. |
| `final_state` | `ARCHIVED` \| `CLOSED` | Sí | Distingue archivo de cierre; Tema 07 retira el material en ambos. |

Envelope estándar (`event_id`, `event_type`, `event_version: 1`, `timestamp`, `producer`) con
`traceparent` y `X-Request-Id` en headers; Tema 07 deduplica por `event_id` igual que los eventos
de material. Depende de **B-7**: si el material termina colgando del template y no de la cohorte,
archivar una cohorte no debería retirarlo, y este caso de uso pasaría a ser solo el descarte de
trabajos pendientes.

## 7. Límites y validaciones

| Regla | Valor | Hoy en el código |
|---|---|---|
| Tamaño máximo | **25 MB** (26.214.400 bytes) | `llm.rag.max-upload-bytes` + `spring.servlet.multipart.max-file-size: 25MB`. Se aplica sobre `size_bytes` declarado **y** sobre lo descargado. |
| Tipo | Uno de los 12 del contrato v1.3.0 + firma del tipo declarado | `DocumentUploadValidator.validateDocumentSignature`; CSV/TXT sin firma (los protege el SHA-256). |
| Integridad | SHA-256 del objeto descargado = `content_hash.value` | Nuevo. Si no coincide → `HASH_MISMATCH`, no se indexa. |
| Calidad de ingesta | Umbrales de doc 12 §11 (caracteres por página, no imprimibles, páginas sin chunks) | Parcial. Un material que no los supera queda `FAILED` / `QUALITY_CHECK_FAILED`. |

## 8. Compatibilidad hacia atrás

- **Aditivo.** No cambia ninguna operación ni evento publicados. Se agregarían paths nuevos al
  OpenAPI (versión menor) y un mensaje nuevo **propuesto** al AsyncAPI, con `event_version: 1`.
- La subida multipart actual (`POST /api/llm/rag/documents`, usada por el docente vía Gateway)
  **sigue funcionando** mientras se adopta esto; su retiro, o su paso a "solo laboratorio", se
  acuerda aparte.
- Consumidores tolerantes: campos desconocidos se ignoran; los campos nuevos que se agreguen después
  serán opcionales.
- **Impacto interno de Tema 07, fuera de este contrato:** guardar referencia, hash,
  `courseTemplateId`, `unit` y `visibility` requiere una migración de `rag_documents`/`rag_chunks`
  y dejar de escribir `pdf_bytes`. Se pide aparte, **después** de cerrar B-7 (AGENTS.md §3).

## 9. Preguntas abiertas

### Para Tema 02

1. **T02-1 (B-7):** ¿el material cuelga del template o de la cohorte? ¿Puede haber material propio
   de una cohorte además del heredado del template? ¿Qué id va como `course_id` en la key Kafka?
2. **T02-2:** ¿Siguen contando con mandarnos material para indexar? (El endpoint de ingesta no
   figura en el contrato v1.) Si no, ¿quién dispara la ingesta: el docente desde nuestro front?
3. **T02-3:** ¿Alternativa A (HTTP + `202`) o B (evento en `courses.events`)?
4. **T02-4:** ¿Qué identificador estable y qué esquema de versiones tienen para un material?
5. **T02-5:** ¿Necesitan enterarse del resultado de la indexación? ¿Por evento en `llm.events`
   (`MATERIAL_INDEXED` / `MATERIAL_INDEXING_FAILED`) o consultando el job?
6. **T02-6:** En la alternativa B, ¿publican con outbox y reintentan con el mismo `event_id`? ¿Qué
   `producer` usan (`tema-02-courses-service`)?
7. **T02-7:** ¿Hay materiales que no sean PDF (DOCX, PPTX, imágenes)? ¿Tienen escaneados?
8. **T02-8:** Al archivar una cohorte, ¿el material del template sigue disponible para otras
   cohortes? ¿Al clonar un curso se clona la referencia o se publica de nuevo?
9. **T02-9:** ¿Quién marca la `visibility` (teoría para el alumno vs. soluciones solo para el
   docente)? ¿El docente al subir?
10. **T02-10:** ¿Pueden enviar `unit`/`topic` desde el modelo del curso, o lo infiere Tema 07?

### Para plataforma (bucket compartido)

> Propuesta concreta para P-1 a P-3 (esquema de buckets, credenciales de solo lectura, convención de
> keys, integridad por hash) y laboratorio con MinIO: [propuesta de almacenamiento compartido](plataforma-almacenamiento-material-propuesta.md) (#3966).

1. **P-1:** ¿Hay un MinIO/S3 compartido de plataforma o cada equipo levanta el suyo? (Doc 12 §4:
   "si cada equipo levanta su propio MinIO, son doce".)
2. **P-2:** ¿Cómo lee Tema 07 un objeto de Tema 02? Opciones: (a) URI prefirmada con vencimiento
   en el payload, (b) credencial de solo lectura sobre el bucket de Tema 02, (c) descarga por el
   Gateway desde un endpoint de courses-service. ¿Cuál admite la regla de "sin HTTP directo"?
3. **P-3:** ¿El bucket tiene versionado (`versionId`) y política de retención? ¿Qué pasa si Tema 02
   borra el objeto después de indexado?
4. **P-4:** Scope nuevo `llm.rag.ingest` para `courses-service` (alternativa A): alta en Tema 01.

### Internas de Tema 07

1. **L-1:** Documentar en el OpenAPI las operaciones `/rag/**` que ya existen en el código y hoy
   no figuran.
2. **L-2:** Migración de referencia + hash + claves de B-7, y retiro de `pdf_bytes` (§8), después
   de cerrar B-7.
3. **L-3:** Si se elige B, registrar `COURSE_MATERIAL_PUBLISHED` / `COURSE_MATERIAL_RETIRED` como
   consumo **propuesto** en el AsyncAPI y en el skill `llm-service-kafka-contract`.

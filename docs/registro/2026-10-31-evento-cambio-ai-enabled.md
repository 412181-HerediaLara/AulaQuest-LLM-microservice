# Invalidación de caché de `ai_enabled` por evento: `COURSE_COHORT_AI_TOGGLED`

Fecha: 2026-10-31. Rama: `feature/ai-enabled-change-event`.
Cambio de contrato aditivo: AsyncAPI 9.21.0. Sin migraciones de base de datos ni cambios en DDL/DML.

## Decisión anterior

El 2026-10-24 ([registro](2026-10-24-ttl-cache-ai-enabled.md)) se redujo el TTL de la caché en memoria de
`ai_enabled` por cohorte de 60 s a 10 s (`LLM_COURSES_AI_ENABLED_CACHE_TTL_SECONDS`) para mitigar la demora
en propagar el encendido o apagado de IA configurado en Courses. No había evento en el bus, por lo que un
cambio tardaba hasta 10 s en surtir efecto y generaba hasta 6 consultas por minuto por cohorte en uso.
Reducir aún más el TTL aumentaría innecesariamente el tráfico sobre el API Gateway y `courses-service`.

## Motivo

Permitir que la invalidación sea reactiva cuando el docente cambia el modo de la cohorte en
Cursos. Al llegar el evento Kafka, la caché se invalida sin esperar al TTL. El TTL pasa a ser solo un
mecanismo de respaldo y, una vez que Tema 02 adopte el evento en
producción, podrá aumentarse a 300 s, reduciendo sustancialmente las consultas HTTP hacia Cursos.

## Regla vigente

1. **Evento propuesto:** `COURSE_COHORT_AI_TOGGLED` en el tópico `courses.events`, clave `course_cohort_id`,
   emitido por `tema-02-courses-service` tras el commit que persiste el cambio de `ai_enabled` en la cohorte.
2. **Invalidación pura (solo borra):** al consumir un evento válido, `llm-service` borra la entrada de la
   cohorte en su caché en memoria (`GatewayCourseAiEnabledClient`). **No lee** `ai_enabled` del payload del
   evento: Cursos continúa siendo la única fuente de verdad y la próxima petición HTTP traerá el valor
   fresco y confirmado.
3. **Idempotencia defensiva:** borrar la entrada en memoria es una operación idempotente; eventos
   duplicados o recibidos fuera de orden no generan inconsistencias ni requieren reserva en base de datos.
4. **Consumer group propio:** listener `CourseAiToggledListener` configurado con group
   `tema-07-llm-service-ai-cache-group`, separado de `CourseMaterialListener` (`tema-07-llm-service-group`)
   para que Kafka no reparta particiones entre ambos consumidores, evitando pérdidas de eventos en el RAG.
5. **Offset inicial `latest`:** `auto.offset.reset = latest`, ya que la caché reside exclusivamente en
   memoria del proceso y eventos anteriores al arranque no aportan información relevante.
6. **Feature flag:** el listener permanece protegido por la propiedad
   `llm.courses.ai-enabled-events.enabled` (`LLM_COURSES_AI_ENABLED_EVENTS_ENABLED`, por defecto `false`),
   inactivo hasta que Tema 02 comience a publicar el evento en el entorno compartido.
7. **Efecto con Cursos caído:** tras un evento se descarta el último valor conocido; si Cursos está caído
   en ese instante, el modo queda `UNKNOWN` (fail-closed: no habilita consumo de LLM).
8. **Límite conocido:** la caché es por proceso en memoria. Con una réplica única opera de forma directa.
   En un escenario con múltiples réplicas en el mismo consumer group, solo una consumiría el evento y
   borraría su caché mientras las demás esperarían al vencimiento del TTL; requeriría groups dedicados por
   instancia o un bus interno de invalidación.

## Documentos corregidos

- `docs/contracts/llm-service.asyncapi.yaml` (versión 9.21.0, mensaje `CourseCohortAiToggled`, esquema `CourseCohortAiToggledEvent`, operación `consumeCourseCohortAiToggled`, nota en canal `courses.events`).
- `docs/contracts/KAFKA_EVENT_STANDARD.md` (§4, fila del evento propuesto en `courses.events`).
- `docs/contracts/equipos/tema-02-cursos-y-matricula.md` (§3.5, solicitud del evento y formato acordado).
- `docs/03-capacidades-de-ia/09-modo-ia-por-curso.md` (§1, §2 y P9 paso 2 actualizado a listo de nuestro lado).

## Evidencia

- Gate: `./mvnw verify -DforkCount=2` en verde sobre `5d243929e` (9488 tests unitarios y 1840 de integración en `app`, 95,98 % de líneas).

- Pruebas unitarias: `CourseAiToggledListenerTest`, `GatewayCourseAiEnabledClientTest` y `CourseMaterialListenerTest`.
- Pruebas de integración: `CourseAiToggledIT` y `CourseAiToggledDisabledIT` (con Kafka y validación de toggle).
- Validación de contratos: `CourseMaterialIngestionAsyncApiContractTest` y verificación sintáctica del YAML AsyncAPI.

# EP-09 — VIDEO de YouTube, dead-letter observado y E2E de ingesta

Fecha: 2026-10-17. Épica EP-09 (RAG). Rama: `fix/ep09-rag-correcciones`. Base del contrato:
bilateral v1.4.0 / AsyncAPI principal v9.7.0.

## Decisión anterior

El contrato v1.4.0 dejaba LINK/VIDEO como propuestos y apagados, pero no fijaba que el `url` de un
VIDEO fuera de YouTube (único proveedor de subtítulos que llm-service sabe leer), y el contador de
rechazos de `courses.events` solo cubría la falta de `traceparent`. Un rechazo previo al encolado
(payload inválido, origen deshabilitado, evento no procesable) no disparaba ninguna alerta porque no
dejaba job ni entrada de outbox.

## Motivo

Cerrar las brechas IMP-02, IMP-05, IMP-06, IMP-07, IMP-08 e IMP-09 de la spec de material
(llm-service ↔ Cursos, contrato v1.4.0): habilitar VIDEO por configuración, restringirlo a YouTube,
dar señal a todo dead-letter de `courses.events`, agregar un E2E por Kafka y dejar la adenda y el
registro.

## Regla vigente

- **IMP-02 · VIDEO = link de YouTube.** `LLM_RAG_SOURCES_VIDEO_ENABLED` (default `false`) viaja en
  `compose.server.yaml`; el worker ya soporta la extracción de captions
  (`llm.rag.video.enabled: true`). En el server se enciende en `.env`
  (`LLM_RAG_SOURCES_VIDEO_ENABLED=true`) y se necesita egress a `youtube.com`/`youtu.be`. Un VIDEO
  sin `url` sigue yendo a dead-letter.
- **IMP-09 · `url` de VIDEO restringido a YouTube.** El contrato y `CourseMaterialListener`
  (`rejectExternal` + `isYouTubeUrl`) exigen host `youtube.com` (o subdominio) o `youtu.be`, con
  esquema `http`/`https`; cualquier otro host va a dead-letter con motivo claro. Un VIDEO válido
  sigue indexándose.
- **IMP-05 · dead-letter observado.** `CourseMaterialListener.deadLetter` cuenta **todo** descarte de
  `courses.events` en `llm.rag.ingestion.events.rejected{reason}` con motivos cerrados
  (`traceparent`, `request_id`, `event_id`, …, `invalid_published`, `invalid_retired`,
  `invalid_archived`, `source_type`, `source_disabled`, `malformed_json`, `unprocessable`). La alerta
  nueva `RagCoursesEventsDeadLettered` cubre los motivos distintos de `traceparent` (que conserva su
  alerta propia).
- **IMP-06 · E2E por Kafka.** `scripts/e2e-ingesta-kafka.sh` publica un VIDEO con y sin headers y
  comprueba job SUCCEEDED, documento activo con chunks con embedding, `MATERIAL_INDEXED` en el outbox
  y, en el caso negativo, `event_dead_letter` sin job encolado.
- **IMP-07 · Adenda a Cursos.** `docs/contracts/equipos/tema-02-adenda-link-video-borrador.md` fija
  los campos de LINK/VIDEO, ejemplos y las cuatro preguntas para Tema 02.
- **IMP-03 (LINK) · opcional.** El flag `LLM_RAG_SOURCES_LINK_ENABLED` queda en `false` por defecto;
  encenderlo depende de que la extracción HTML devuelva texto en modo SIN IA y de la confirmación del
  PO.
- **IMP-04.** Ya resuelto en v9.6.0 (`MATERIAL_INDEXING_FAILED`); no se reabre.

## Fuentes

- `compose.server.yaml` (bloque RAG), `.env.example`.
- `app/.../messaging/kafka/consumer/CourseMaterialListener.java`,
  `app/.../application/service/{RagMaterialIngestionService,RagMetrics}.java`.
- `docs/05-operacion-y-despliegue/02-observabilidad/alertas/{rag-alerts.yml,rag-alerts.tests.yml}`.
- `scripts/e2e-ingesta-kafka.sh`.
- `docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml` (v1.4.0) y
  `docs/contracts/llm-service.asyncapi.yaml` (v9.7.0).
- `docs/contracts/equipos/tema-02-adenda-link-video-borrador.md`.

## Documentos corregidos

- Contrato bilateral v1.4.0 (pattern de YouTube para VIDEO) y AsyncAPI principal v9.7.0 (espejo).
- `docs/03-capacidades-de-ia/rag-e-ingesta/05-spec-ampliacion-contrato-material.md` (corrección 6).
- `docs/03-capacidades-de-ia/rag-e-ingesta/03-operacion-y-contrato-de-ingesta.md` (§6).
- `docs/06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/ingesta.md`.
- Este registro y su fila en `docs/registro/README.md`.

## Responsable

Implementación: equipo `llm-service` (Tema 07). Confirmación de campos LINK/VIDEO y host de VIDEO:
Tema 02.

## Evidencia

- `git diff --check`: sin errores.
- `./mvnw clean compile`: BUILD SUCCESS.
- `./mvnw -pl app -am test -Dtest='CourseMaterialListenerTest,RagMaterialIngestionServiceTest,RagMetricsTest,RagAlertsRulesTest,MaterialIngestionContractConformanceTest,CourseMaterialIngestionAsyncApiContractTest,RequestIdAsyncApiContractTest'`: 308 pruebas, 0 fallos.
- `./mvnw -pl app -am checkstyle:check`: 0 violaciones.
- `./mvnw -pl app -am pmd:check`: BUILD SUCCESS.
- `bash scripts/validate-rag-alerts.sh --skip-exit-code=77`: `promtool test rules` SUCCESS (incluye la
  prueba de la alerta nueva).
- `./mvnw verify`: Checkstyle y PMD verdes; cobertura de instrucciones del bundle **93.10 %** y de
  `domain.rag` **98.11 %** (≥ 90 %). Quedó en rojo por **2 fallos flaky** de `ModerationEndToEndIT`
  (`cae2VerdictWaitsInTheOutboxUntilTheRelayRunsAndIsPublishedOnce`,
  `cae2AFailedSendKeepsTheEventInTheOutboxAndTheNextPassPublishesItOnce`), ajenos al RAG; la re-ejecución
  aislada del IT pasa 12/12.
- `scripts/e2e-ingesta-kafka.sh`: `bash -n` sin errores; ejecución E2E real pendiente de correrlo con el
  compose arriba y egress a YouTube.
- Egress de `youtube.com`/`youtu.be`: verificado desde el host (`HTTP 200`); la verificación desde el
  contenedor de llm-service queda para la corrida del E2E.
- **Pendiente (lo corre una persona):** re-ejecutar `./mvnw verify` hasta verde y `./mvnw jacoco:report`
  con el bundle ya mergeado, más el E2E real contra el compose.

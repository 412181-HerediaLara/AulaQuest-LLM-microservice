# Correcciones de la revisión — extracción de VIDEO por innertube (EP-09 / HU 4477)

**Fecha:** 2026-10-17 · **Rama:** `fix/rag-fixes` · **Contrato:** bilateral **v1.5.0** (mismos campos y enum; solo se declaró LINK/VIDEO implementados).

## Contexto

A partir de las revisiones "Pedir cambios" del PR de ingesta de VIDEO por captions, se ajustó la
extracción (cliente innertube ANDROID) y la clasificación de fallos. El contrato sube a **v1.5.0**
(marca LINK/VIDEO implementados; conformidad de Tema 02 obtenida el 2026-10-18) y los flags
`LLM_RAG_SOURCES_VIDEO_ENABLED` / `_LINK_ENABLED` quedan en **`true` por defecto**.

## Cambios

1. **Disponibilidad vs. bloqueo.** Sólo es transitorio (`TranscriptBlockedException`, con backoff) el
   `429`, los `5xx`, la red y `playabilityStatus=LOGIN_REQUIRED` ("no sos un bot"). Un `playabilityStatus`
   `ERROR`/`UNPLAYABLE`, un cuerpo no-JSON o vacío, un 4xx persistente y un track vacío son **permanentes**
   (`TranscriptNotFoundException` → `TRANSCRIPT_UNAVAILABLE` → `INVALID_FILE`): un video eliminado no se
   reintenta para siempre.
2. **Transitorio acotado.** Se elimina el `catch (RuntimeException)` genérico: un rechazo del guard SSRF
   o un error de programación es permanente y no infla `llm.rag.video.transcript.blocked`.
3. **API key sin default en el código.** `application.yml`, `compose.server.yaml` y `.env.example`
   dejan `innertube-api-key` vacía; el cliente la relee de la página `watch`, la **cachea con TTL** y
   loguea el fallo en `debug`. (AGENTS §3.5.)
4. **Mapeo `TRANSCRIPT_BLOCKED`.** Se mantiene el enum del contrato: un bloqueo de captions que agota
   los reintentos se publica como `EMBEDDING_UNAVAILABLE` (republicable), no `INVALID_FILE`. Queda
   documentado en la `failure_reason.description` del contrato bilateral; distinguirlo exigiría un
   código nuevo (cambio de contrato).
5. **Menores.** Idioma en `context.client.hl` además de `Accept-Language`; URL del player con
   `UriComponentsBuilder`; el id de YouTube decodifica `v=` y ya no acepta una ruta arbitraria de 11
   caracteres en `youtube.com`.

## Decisiones de alcance

- **Fuera de alcance:** cambios en el dominio del tutor. El E2E valida el ciclo **contra el tutor**
  (`POST /api/llm/tutor/interactions`) y encadena `scripts/smoke-tutor-desplegado.sh`, sin modificar
  el tutor. La respuesta del tutor no expone `fuentes[]`; la evidencia de recuperación es indirecta.
- **H2 descartado:** la autorización de `/rag/chat` (clase C, `requireLearner`) no se toca en este
  trabajo; queda como observación para un PR futuro.
- **H1 descartado:** el RAG ya usa un modelo de embedding, así que un seed del embedding fake sería
  no-op.

## Notas para la revisión

- **Cliente innertube no oficial:** la extracción usa el cliente ANDROID del player innertube. Es una vía
  no oficial (YouTube puede rotar `clientVersion`/la key; hay fallback de key desde `watch`). Queda
  documentado en [ADR-028](../00-gobierno-y-evolucion/adr/ADR-028-extraccion-captions-video-innertube.md).
- **Tests reemplazados (no eliminados):** `rejectsAVideoUrlPointingToTheCloudMetadataService` se
  reemplazó por `rejectsAVideoUrlThatDoesNotExposeAYouTubeId` (la URL del usuario ya no se descarga:
  solo se extrae el id de 11 caracteres). El SSRF del track sigue cubierto por
  `rejectsATrackUrlPointingToTheCloudMetadataService`.

## Pendiente operativo

- Los flags quedan en `true` por defecto; si se quiere apagar LINK/VIDEO, `LLM_RAG_SOURCES_VIDEO_ENABLED=false`
  / `_LINK_ENABLED=false` en el `.env` del server.
- **Reproceso:** el `event_id` del video de prueba ya está en `kafka_consumed_events`; requiere que
  Tema 02 **republique con `event_id` nuevo**.

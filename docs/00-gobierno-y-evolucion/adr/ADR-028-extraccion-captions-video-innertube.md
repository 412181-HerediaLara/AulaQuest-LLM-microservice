# ADR-028 — Extracción de la transcripción de un VIDEO por el player innertube de YouTube

- **Estado:** Aceptado (2026-10-17) como **medida transitoria**. **Aprobado por el equipo el
  2026-10-18** (suplantación del cliente ANDROID / términos de uso).
- **Fecha:** 2026-10-17.
- **Origen:** rama `fix/rag-fixes` (EP-09, HU 4477). Contrato bilateral de material v1.5.0.
- **Relación con otros ADR:** no afecta ADR-006 (embeddings locales, en `02-decisiones-y-pendientes.md`) ni
  [ADR-023](ADR-023-proveedor-de-embeddings-rag.md) (embeddings); complementa
  [ADR-025](ADR-025-arquitectura-doble-implementacion-rag.md). No agrega migraciones ni dependencias.
- **Numeración:** ID local de la carpeta `adr/`; se toma 028 porque 001–027 ya están usados.

## Contexto

El contrato de ingesta por referencia define `source_type=VIDEO` como un link de YouTube cuya
transcripción indexa `llm-service`. La primera implementación scrapeaba la página `watch` y seguía su
pista `timedtext`. YouTube pasó a exigir **PO Token** a esa ruta (la página trae `&exp=xpe`) y responde
`200/204` con **cuerpo vacío**, así que la extracción fallaba de forma permanente para todos los videos.

## Decisión

Obtener los captions por el endpoint **innertube `player`** con el cliente **`ANDROID`**
(`clientName=ANDROID`, `clientVersion` configurable, hoy `20.10.38`), que no exige PO Token, y
descargar la pista elegida como `json3`:

1. `POST /youtubei/v1/player` (cliente ANDROID) → `captions.playerCaptionsTracklistRenderer.captionTracks`.
2. Elegir la pista por **idioma del material → manual (`kind != asr`) → primera**; normalizar el
   parámetro `fmt=` y descargar `json3`.
3. La **API key** no vive en el repositorio: se toma de una variable de entorno opcional
   (`LLM_RAG_VIDEO_INNERTUBE_API_KEY`) y, si está vacía o el player la rechaza, se relee de la página
   `watch` (`"INNERTUBE_API_KEY"`). Con el UA móvil, `www.youtube.com/watch` **redirige** a
   `m.youtube.com/watch`, así que el cliente **sigue el redirect a mano**, valida cada salto con el
   guard de SSRF (`OutboundUrlGuard.requirePublicHttpUrl`) y lo acota con
   `LLM_RAG_VIDEO_MAX_REDIRECTS` (default 2). Si aun así no obtiene key, **invoca el player igual**
   (responde sin key) y solo clasifica el fallo si el player falla.

## Alternativas consideradas

- **API oficial de captions:** no existe una estable y pública para terceros.
- **Transcriptor propio / Whisper sobre el audio:** fuera de alcance; suma descarga de audio, cómputo y
  dependencias, y el material ya es un video público de YouTube.
- **Mantener el scraping de `watch`:** **descartado** (bloqueado por PO Token).

## Consecuencias

- **Fragilidad:** YouTube puede rotar `clientVersion` y la API key. Mitigado con variables configurables
  (`LLM_RAG_VIDEO_CLIENT_VERSION`, `LLM_RAG_VIDEO_INNERTUBE_API_KEY`) y con el fallback de la key desde
  `watch`.
- **Términos de uso:** el cliente se hace pasar por la app ANDROID; es una vía **no oficial** de
  captación de captions. Se asume el riesgo mientras no haya una API estable.
- **Clasificación de fallos:** un bloqueo del proveedor (429/5xx, cuerpo vacío o `playabilityStatus`
  distinto de `OK`) es **transitorio** y se reintenta con backoff; un video sin captions
  (`playabilityStatus=OK` sin pistas) es **permanente**. Un bloqueo de captions que agota los
  reintentos se publica como `EMBEDDING_UNAVAILABLE` (republicable), no `INVALID_FILE`; el contrato no
  cambia y la causa fina (key ausente/rechazada, video bloqueado, 429/5xx) queda en `last_error` y en
  los motivos internos de la excepción.
- **Resiliencia al redirect (2026-10-18):** el GET `watch` con UA ANDROID responde `302` a
  `m.youtube.com`; no seguirlo dejaba al cliente sin key y abortaba la ingesta con
  `TRANSCRIPT_BLOCKED` **antes** de llamar al player. Ahora se sigue el redirect validando cada hop
  con el guard de SSRF y, sin key, el player se invoca igual.
- **Sin dependencias ni migraciones nuevas.** No expone material del docente a terceros: el material ya
  es un link público de YouTube.

## Vigencia y reversión

Medida transitoria. Se revisa si YouTube cierra la vía o si aparece una API estable de captions. Se
puede desactivar sin tocar código con `LLM_RAG_SOURCES_VIDEO_ENABLED=false` (los VIDEO pasan a
dead-letter) o apagar la extracción con `LLM_RAG_VIDEO_ENABLED=false`.

## Qué tendría que pasar para revisarla

Que YouTube bloquee el cliente ANDROID (obligando a otro cliente/estrategia) o que el costo de un
transcriptor propio se vuelva aceptable; o que Tema 02 deje de publicar `source_type=VIDEO`.

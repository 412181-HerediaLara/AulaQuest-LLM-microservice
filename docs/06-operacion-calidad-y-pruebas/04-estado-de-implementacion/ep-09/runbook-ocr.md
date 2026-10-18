# Runbook — OCR (Tesseract): evitar el crash de la JVM y garantizar tessdata

- **Ámbito:** ingesta de imágenes (`image/png`, `image/jpeg`, `image/webp`) y de páginas
  escaneadas de PDF con OCR (HU #3989, HU OCR).
- **Síntoma que atiende:** publicar una imagen con el OCR habilitado **reinicia el contenedor**
  (`RestartCount` sube, el job queda `RUNNING`) en vez de fallar la ingesta.

## Síntoma

En los logs del servicio, justo antes del reinicio:

```
Error opening data file ./spa.traineddata
Failed loading language 'spa'
Tesseract couldn't load any languages!
# SIGSEGV ... C  [libtesseract.so.5.0.5+0xd2c72] tesseract::Tesseract::recog_all_words(...)
# hs_err_pid1.log
```

Un `SIGSEGV` **no es una excepción Java**: ningún `catch` lo atrapa, así que tumba toda la JVM. Es
un fallo de **disponibilidad**, no solo de la ingesta: un único material de imagen reinicia el
servicio. El job `RUNNING` se reclama como *stale* a los 15 min y vuelve a crashear (crash-loop).

## Causa

Tesseract no encuentra `spa.traineddata`/`eng.traineddata`: `TESSDATA_PREFIX` no estaba seteado y
`llm.rag.ocr.data-path` quedó vacío, así que Tess4J busca en el CWD (`/app`) y no carga ningún
idioma. Al invocar `doOCR`, el binario nativo hace `SIGSEGV` en `recog_all_words`. Los datos reales
están en `/usr/share/tesseract-ocr/5/tessdata`.

## Mitigación inmediata (sin desplegar)

1. **Apagar el OCR**: `LLM_RAG_OCR_ENABLED=false`. Las imágenes se rechazan de forma permanente con
   `UNSUPPORTED_MEDIA_TYPE` (no se invoca Tesseract), sin crash.
2. **Cortar el crash-loop**: cerrar el job `RUNNING` del material problemático (evita que el reclamo
   *stale* lo vuelva a ejecutar).

## Fix

La configuración y las guardas de la Fase 1 ya están en el repo:

| Archivo | Clave | Valor |
|---|---|---|
| `Dockerfile` | `TESSDATA_PREFIX` | `/usr/share/tesseract-ocr/5/tessdata` |
| `compose.server.yaml` | `LLM_RAG_OCR_DATA_PATH` | `${LLM_RAG_OCR_DATA_PATH:-/usr/share/tesseract-ocr/5/tessdata}` |
| `compose.server.yaml` | `LLM_RAG_OCR_FAIL_FAST` | `${LLM_RAG_OCR_FAIL_FAST:-true}` |
| `application.yml` | `llm.rag.ocr.data-path` / `fail-fast` | `TESSDATA_PREFIX` / `true` |

Guardas de código:

- `Tess4jOcrAdapter` comprueba **antes de invocar el nativo** que el data-path exista y que cada
  idioma de `llm.rag.ocr.language` tenga su `<lang>.traineddata`. Sin eso, devuelve "sin texto" y
  nunca toca Tesseract (evita el `SIGSEGV`).
- `ImageTextExtractor.ensureAvailable()` rechaza la imagen con `UNSUPPORTED_MEDIA_TYPE` si el OCR está
  apagado o no disponible.
- `OcrStartupValidator` valida al arrancar: con `fail-fast=true` (default) el servicio **no
  arranca** si el OCR está habilitado sin tessdata válido; con `fail-fast=false` queda degradado.

## Verificación

1. Arranque con tessdata válido: el servicio levanta y una imagen con texto se indexa (`SUCCEEDED`,
   chunks con fuente `FIGURE`).
2. Diagnóstico de configuración: con `LLM_RAG_OCR_ENABLED=true` y un `LLM_RAG_OCR_DATA_PATH`
   inválido, con `fail-fast=true` el arranque falla con un mensaje accionable (sin loguear la ruta);
   con `fail-fast=false` levanta y rechaza imágenes con `UNSUPPORTED_MEDIA_TYPE`.
3. `RestartCount` del contenedor estable durante la prueba (no hay `SIGSEGV`).

## Métrica

`llm_rag_ocr_unavailable_total{reason=...}` — `data_path_missing` o `language_missing`. Se registra
una sola vez al detectar la indisponibilidad (no por request). Si aparece, revisar
`LLM_RAG_OCR_DATA_PATH`/`TESSDATA_PREFIX` antes de habilitar el OCR.

## Fuera de alcance (fase 2, pendiente)

Aislar el OCR en un subproceso (o contenedor aparte) para que un crash nativo no tumbe la API, y un
*circuit breaker* que deshabilite el OCR tras N fallos nativos. La Fase 1 elimina el caso conocido
(config inválida) sin ese aislamiento.

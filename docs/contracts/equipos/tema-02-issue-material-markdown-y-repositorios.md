# Resolución de la issue de contrato con Tema 02 — `REPOSITORY` aprobado, editor Markdown descartado

> **Estado: RESUELTA (2026-10-24).** Tema 02 respondió a las dudas G/A/B de la issue #220. El
> resultado se aplicó al contrato bilateral **v1.6.0** y al AsyncAPI principal **v9.12.0**. Este
> archivo conserva la decisión; la especificación vigente es el contrato y el
> [registro del cambio](../../registro/2026-10-24-contrato-ingesta-repositorio-1.6.0.md).

---

## Resultado

| Pregunta | Respuesta de Tema 02 | Consecuencia |
|---|---|---|
| **G1** — ¿repositorios de GitHub? | **SÍ**, implementado en su `develop` (PR #222) | Se acuerda el **Bloque A** |
| **G2** — ¿editor de Markdown? | **NO**, fuera del roadmap del TPI | Se descarta el **Bloque B** completo |

El Bloque B incluía `supersedes_version`, la semántica de edición por versión y el editor. **No se
aplican.**

## Contrato vigente (v1.6.0)

- `source_type` → `[FILE, LINK, VIDEO, REPOSITORY]`.
- `REPOSITORY` exige `url` (`https://github.com/...`) y el objeto `repository`.
- `repository` exige `provider` (`GITHUB`), `owner`, `repo`, `ref` y **`commit_sha`**; `path` y
  `license` son opcionales.
- `commit_sha` es la revisión que se indexa; `ref` es informativa y no se re-resuelve.
- `title` es opcional (Cursos lo envía siempre).
- `version` es monotónica **solo para `REPOSITORY`**: `n+1` al refrescar a un commit nuevo. Para
  `FILE`/`LINK`/`VIDEO` sigue en 1.
- `text/markdown` se mantiene en el enum para un `.md` subido como `FILE`, sin semántica de editor.
- `unit` y `topic` quedan **deprecados**: se aceptan y no se aplican al RAG.
- `failure_reason` no cambia: estructura inválida → `INVALID_FILE`; repo sin archivos indexables →
  `QUALITY_CHECK_FAILED`.

## Qué se descartó

- Editor de Markdown, alta/edición/baja con lock optimista y `supersedes_version`.
- Nomenclatura obligatoria `NN-slug`, preflight bloqueante, vocabulario de unidades y modo `LEGACY`.
  La selección de archivos es una política interna de `llm-service` (README de raíz → `docs/**` →
  ruta; 200 archivos, 10 MB de texto, 5 MB por archivo).
- Repositorios privados: solo públicos en el MVP.
- Bloqueo por licencia: se registra la SPDX cuando existe y se advierte, sin bloquear.

## Respuestas de Tema 02 que fijaron el alcance

- **A1/A2:** confirman `source_type = REPOSITORY` y el objeto `repository`.
- **A3:** Cursos siempre resuelve y envía el `commit_sha` inmutable.
- **A4/A5:** la nomenclatura de carpetas **no** es bloqueante; la unidad viaja en `unit` y no se usa
  en el RAG.
- **A7:** solo repositorios públicos; Cursos rechaza privados con 422.
- **A8:** sin licencia no se bloquea el alta.
- **A9:** límites de 200 archivos y 10 MB aceptados.
- **A10:** `INVALID_FILE` alcanza; no se agrega `STRUCTURE_INVALID`.
- **A11:** no se agrega endpoint de preflight.
- **A12/A15:** publicación reproducible por `commit_sha`; URL canónica de GitHub.
- **A13:** el refresh a un commit nuevo publica una versión nueva.
- **A14:** `title` siempre presente en el alta.
- **G2/B1–B10:** editor descartado.

## Seguimiento operativo

1. **Cursos** deja de emitir el `LINK` transitorio al permalink del commit y pasa a publicar
   `REPOSITORY`. `llm-service` ya rechaza un `LINK` con host `github.com`.
2. **llm-service** habilita `llm.rag.sources.repository-enabled` cuando Cursos confirme la emisión
   de `REPOSITORY` en el entorno correspondiente.
3. El refresh de Cursos a un commit nuevo publica `version = n+1` sobre el mismo `material_id`.
4. Ninguna migración nueva: se usa `V184__rag_repository_and_markdown.sql`.

## Referencias

- [Contrato bilateral v1.6.0](llm-service-courses-service-material-ingestion.asyncapi.yaml).
- [AsyncAPI principal v9.12.0](../llm-service.asyncapi.yaml).
- [Registro del cambio](../../registro/2026-10-24-contrato-ingesta-repositorio-1.6.0.md).
- [Spike 06 §15](../../03-capacidades-de-ia/rag-e-ingesta/06-spike-rag-repositorio-github.md).

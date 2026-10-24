# Contrato de ingesta de material v1.6.0 — origen `REPOSITORY` y recorte del editor Markdown

> **Fecha:** 2026-10-24
> **Contratos afectados:**
> [`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml)
> (bilateral, v1.5.0 → **v1.6.0**) y
> [`llm-service.asyncapi.yaml`](../contracts/llm-service.asyncapi.yaml) (principal, v9.11.1 → **v9.12.0**).
> **Issue:** #220 (Tema 02 acordó el origen `REPOSITORY` y descartó el editor de Markdown).

## Qué decía antes

El contrato v1.5.0 conocía `source_type` en `[FILE, LINK, VIDEO]`. Un material publicado por
`COURSE_MATERIAL_PUBLISHED` era un archivo (`FILE`), una página (`LINK`) o un video (`VIDEO`). No
existía forma de declarar un repositorio de GitHub, `version` era "en esta etapa siempre 1" y
`unit`/`topic` viajaban como metadatos opcionales.

## Por qué se modifica

Tema 02 implementó la carga de material desde repositorios públicos de GitHub (PR #222) y pidió
acordar el contrato. En la misma issue respondió:

- **G1 = SÍ:** los repositorios son un origen real; Cursos resuelve la URL, congela el commit SHA y
  publica el evento.
- **G2 = NO:** no habrá editor de Markdown ni versionado concurrente en el alcance del TPI.
- La nomenclatura `NN-slug` **no** debe bloquear el alta: los docentes vinculan repositorios de
  código legítimos (`src/`, `docs/`, `app/`).
- Solo repositorios **públicos**; sin licencia no se bloquea; `INVALID_FILE` alcanza como código de
  fallo.
- `unit`/`topic` no se aplican al RAG.

## Qué dice ahora

1. **`source_type`** suma `REPOSITORY`.
2. **`url`** es obligatoria para `REPOSITORY` y debe ser `https://github.com/...`.
3. **`repository`** es obligatorio para `REPOSITORY` y declara `provider` (`GITHUB`), `owner`,
   `repo`, `ref` (informativa), **`commit_sha` obligatorio**, `path` y `license` (opcional). En el
   resto de los orígenes está prohibido.
4. **`title`** se agrega como opcional (Cursos lo envía siempre).
5. **`version`** es monotónica solo para `REPOSITORY`: 1 en el alta y `n+1` cuando Cursos refresca a
   un commit nuevo; un refresh al mismo commit no reindexa. `FILE`/`LINK`/`VIDEO` siguen en 1.
6. **`media_type`** mantiene `text/markdown` para un `.md` subido como `FILE`, sin semántica de
   editor.
7. **`unit` y `topic`** quedan `deprecated`: se aceptan por compatibilidad y no se aplican al RAG.
8. Se **descartan** `supersedes_version`, el editor de Markdown, la nomenclatura obligatoria, el
   preflight y el modo `LEGACY`.
9. `failure_reason` **no cambia**: la estructura inválida se reporta como `INVALID_FILE` y un
   repositorio sin archivos indexables como `QUALITY_CHECK_FAILED`.

## Compatibilidad

- Un emisor que hoy manda `FILE`/`LINK`/`VIDEO` sigue validando sin cambios.
- `unit`/`topic` siguen siendo opcionales y aceptados: no rompe a ningún emisor.
- `version` no cambia para los orígenes existentes.
- Canales, keys, envelope, headers y eventos de resultado no cambian.

## Código alineado

- `CourseMaterialListener`: usa `repository.commit_sha` como revisión, valida provider y
  coincidencia con la URL, y rechaza un `LINK` con host `github.com`.
- `RagIngestionJobWorker` / `RepositoryMaterialExtractor`: la estructura del repositorio ya no
  bloquea la ingesta; un repositorio vacío termina en `QUALITY_CHECK_FAILED`.
- `RepositoryFileSelector`: selección determinista (README de raíz → `docs/**` → ruta), límites de
  200 archivos, 10 MB de texto y 5 MB por archivo, y código fuente opcional.
- `RagMaterialIndexer`: deja de escribir `unit`/`topic` en la metadata del material.
- Migración vigente: `V184__rag_repository_and_markdown.sql` (sin cambios nuevos).

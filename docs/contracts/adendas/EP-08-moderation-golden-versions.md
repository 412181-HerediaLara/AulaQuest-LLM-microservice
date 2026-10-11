# Adenda EP-08 · MOD-H12 — Golden set versionado (contrato 3.5.0)

> **Estado: INTEGRADA.** `GET /admin/moderation/golden/versions` y `POST /admin/moderation/golden/cases` ya están
> en `llm-service.openapi.yaml` (3.5.0), con su controller. Diseño: [`12-moderacion-golden-coherente.md`](../../02-arquitectura-y-plataforma/12-moderacion-golden-coherente.md).

Cambio **aditivo**: dos rutas nuevas bajo `/admin`. No toca ningún esquema v1 de `/api/llm/**` ni el contrato con chat.

- Autorización: la misma del corpus (`backoffice-service`, ADMIN delegado, scope `llm.moderation-corpus.manage`).
  Sin identidad válida 401; sin ADMIN 403.
- `GET /versions`: de la más nueva a la más vieja. Cada versión trae `labels_hash`, `parent_version`, `reason`, `actor`,
  `case_count`, `created_at` y `changes` (`ADDED`, `REMOVED`, `RELABELED`, con severidad `LOW/MEDIUM/HIGH`). Sin textos.
- `POST /cases`: mismo cuerpo que el alta del corpus (`ModerationCorpusCaseInput`, con `reason` obligatorio). 201 con el
  caso, `golden_version` y `corpus_version`. 422 si el mensaje ya está (o es casi idéntico) en el calibration set, la
  categoría no existe, la severidad no es la de su categoría o no coincide con `expected_block`, o una categoría
  protegida quedaría en `LOW`. 400 en un cuerpo inválido.
- El golden no se edita ni se borra: no hay `PATCH` ni `DELETE`.

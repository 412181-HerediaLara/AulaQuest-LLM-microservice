# La lectura de PAR-14 de plataforma usa el endpoint que no exige organización

> **Reemplazado el 2026-11-09** por el [PR 3 del aislamiento por organización](2026-11-09-aislamiento-organizacion-pr3.md):
> ya no hay lectura de plataforma. Se eliminó `PlatformThresholds` y la corrida institucional lee
> el PAR-14 efectivo de la organización que la encoló. Este registro queda como historia.

Fecha: 2026-11-02. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `fix/par14-plataforma-sin-organizacion` (desde `develop`).

## Qué pasaba

Las corridas de calibración institucional (stage `PLATFORM`) se juzgan con el PAR-14 global:
`PlatformThresholds` llama a `BackofficeParameterClient.read(null, "PAR-14")` con un token M2M sin
organización. El cliente pedía `GET /api/backoffice/parameters/{key}/effective`, y el contrato de
Backoffice (`docs/backend/docs/05-endpoints.md`) dice que `/effective` **siempre** exige
`X-Organization-Id`. El Gateway respondía `403 GATEWAY_ORGANIZATION_REQUIRED`, el cliente lo convertía en
`SERVICE_UNAVAILABLE` (`dependency=backoffice`) y la corrida quedaba `FAILED` después de evaluar todos los
casos, con cualquier modelo.

Observado el 2026-11-02 en producción (`develop-e58711d`): la corrida `84b0830d` con qwen/qwen3.8-27b por
OpenRouter terminó con `cause=SERVICE_UNAVAILABLE`. Reproducido desde el contenedor con el mismo token:
`/PAR-14/effective` → 403; `/PAR-14` → 200 con `{"average":5,"dimension":10}`.

## Regla vigente

1. Lectura de plataforma (organización nula): `GET /api/backoffice/parameters/{key}`, que sin header
   devuelve el valor de plataforma.
2. Lectura de una organización: sin cambios, `GET /{key}/effective?organization_id=…` con token de esa
   organización.
3. Una lectura fallida (distinta de 404) deja un `WARN` con la clave y el HTTP o la clase de la excepción;
   nunca el token ni el cuerpo.

Sin cambios de contratos OpenAPI/AsyncAPI propios ni de Backoffice, migraciones ni dependencias.

## Pruebas

`BackofficeParameterClientTest`: la lectura de plataforma pide `/PAR-14` (antes fijaba `/effective`, que
reproducía el error) y un 403 en esa lectura se informa como `SERVICE_UNAVAILABLE`.

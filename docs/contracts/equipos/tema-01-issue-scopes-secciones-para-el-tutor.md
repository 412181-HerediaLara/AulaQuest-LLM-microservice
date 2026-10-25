# Borrador de issue para Tema 01 — scopes de secciones de Cursos para `llm-service`

> **Estado: BORRADOR, NO ABIERTA (2026-10-25).** Solo aplica si se elige la **opción B**: el tutor
> deriva la unidad y su orden del árbol de secciones de Cursos en lugar de recibirlos en el evento. Se
> decide cuando `feature/tutor-rag-unit-scope` esté en `develop` (ver
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8).
> El mismo pedido destraba al `@agente`, que ya lee esas secciones (ficha
> [`2026-10-24-g03-agente-material-sin-scopes`](../../registro/2026-10-24-g03-agente-material-sin-scopes.md)).

---

## Contexto

`llm-service` pide a Cursos, por el API Gateway y con token M2M, la estructura de secciones de una
cohorte (`GET /api/course/course-cohorts/{id}/sections`) y sus restricciones
(`GET /api/course/course-cohorts/{id}/restrictions`). Cursos devuelve `parent_section_id` y
`order_index` por sección, que alcanzan para saber la unidad de primer nivel de cada material y su
orden, sin cambios en Cursos.

Hoy Users rechaza el token: `POST /api/users/public/auth/token` con `scope=course.sections.read`
responde 400 «Scope 'course.sections.read' is not allowed for this client», igual con
`course.restrictions.read` (verificado en server 2 el 2026-10-24).

## Qué se pide

- Habilitar para el cliente `client_credentials` de `llm-service` los scopes:
  - `course.sections.read`
  - `course.restrictions.read`
- Ya están declarados en `needs` de `tpi-integration.yml` del lado de llm-service; falta otorgarlos.

## Qué cambia del lado de llm-service si se elige esta opción

- `GatewayCourseSectionsClient` lee además `order_index`; la unidad sale del ancestro sin padre.
- El orden se cachea por cohorte para no consultar a Cursos en cada pregunta.
- Los reordenamientos se toman solos, sin republicar material.
- V191 (`unit_section_id`, `unit_order`) y los campos de la AsyncAPI 1.8.0 dejan de hacer falta y se
  sacan antes de mergear o en un PR aparte.

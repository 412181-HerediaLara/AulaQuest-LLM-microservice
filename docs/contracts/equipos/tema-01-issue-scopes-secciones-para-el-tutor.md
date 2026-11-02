# Borrador de issue para Tema 01 — scopes de secciones de Cursos para `llm-service`

> **Estado: NO HACE FALTA ABRIRLA (2026-10-31).** Revisado contra `tpi-system-compose` y `tpi-integration.yml`.
> `tpi-system-compose` (`registry/generated/clients.txt`) ya otorga a `llm-service` los scopes
> `course.sections.read` y `course.restrictions.read`, y `tpi-integration.yml` de llm-service ya los declara.
> Aunque no está probado con una llamada real desde producción, a nivel configuración de plataforma los
> scopes ya están otorgados. Solo aplicaría si se elige la **opción B**: el tutor deriva la unidad y su orden
> del árbol de secciones de Cursos en lugar de recibirlos en el evento (ver
> [nota de capacidad](../../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) §8).
> El mismo acceso sirve al `@agente`, que ya lee esas secciones (ficha
> [`2026-10-24-g03-agente-material-sin-scopes`](../../registro/2026-10-24-g03-agente-material-sin-scopes.md)).

---

## Contexto

`llm-service` pide a Cursos, por el API Gateway y con token M2M, la estructura de secciones de una
cohorte (`GET /api/course/course-cohorts/{id}/sections`) y sus restricciones
(`GET /api/course/course-cohorts/{id}/restrictions`). Cursos devuelve `parent_section_id` y
`order_index` por sección, que alcanzan para saber la unidad de primer nivel de cada material y su
orden, sin cambios en Cursos.

Al 2026-10-24 en server 2, Users rechazaba el token: `POST /api/users/public/auth/token` con `scope=course.sections.read`
respondía 400 «Scope 'course.sections.read' is not allowed for this client», igual con
`course.restrictions.read`. Sin embargo, en el compose central (`registry/generated/clients.txt` de
`tpi-system-compose`) los scopes ya fueron otorgados y `llm-service` los tiene declarados en `tpi-integration.yml`.

## Qué se pide

- No es necesario abrir esta issue a menos que en producción continúe fallando la emisión de tokens para estos scopes.
- En caso de requerirse verificación en producción:
  - `course.sections.read`
  - `course.restrictions.read`
- Ya están declarados en `needs` de `tpi-integration.yml` del lado de llm-service y otorgados en la configuración de clientes de Identity.

## Qué cambia del lado de llm-service si se elige esta opción

- `GatewayCourseSectionsClient` lee además `order_index`; la unidad sale del ancestro sin padre. (Riesgo: hoy `SectionItem` no mapea `order_index`, y `CourseSectionService` en Cursos calcula `order_index` como relativo a hermanos en `create` pero global de 0 a n-1 en `reorder`).
- El orden se cachea por cohorte para no consultar a Cursos en cada pregunta.
- Los reordenamientos se toman solos, sin republicar material.
- V191 (`unit_section_id`, `unit_order`) y los campos de la AsyncAPI 1.8.0 dejan de hacer falta y se
  sacan antes de mergear o en un PR aparte.

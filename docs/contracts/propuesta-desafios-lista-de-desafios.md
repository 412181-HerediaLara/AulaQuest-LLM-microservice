# Propuesta para Desafíos: lista de desafíos de una cohorte

Estado: **propuesta de LLM, pendiente de confirmar por el equipo de Desafíos.** La ruta, la
audiencia y el scope los definió LLM para poder probar el flujo; si Desafíos implementa otra
cosa, se cambia la configuración de `GatewayChallengeListClient` (y su lectura de la respuesta,
si la forma cambia).

## Estado real en la plataforma (2026-11-01, auditoría de contratos LLM-001)

- **Ningún servicio expone** `GET /api/challenge/course-cohorts/{courseCohortId}/challenges`. El
  Gateway no tiene el segmento `challenge` ni el servicio `challenge-service`. Fuera del
  laboratorio (fake-gateway), cada llamada termina en `503`.
- El Motor de Desafíos (`/api/engine-challenge`, Tema 03) tiene:
  - `GET /api/engine-challenge/challenges/{challengeId}` y `/{challengeId}/summary`: un desafío
    por id. Con un token de servicio piden el scope `challenges.catalog.read`.
  - `GET /api/engine-challenge/challenges?course_cohort_id={id}` (`listChallenges`): lista todos
    los desafíos de la cohorte en cualquier estado, **pero solo para una persona que enseña en
    esa cohorte**. Con un token de servicio (`challenges.catalog.read`) ignora
    `course_cohort_id` y devuelve el catálogo `PUBLISHED` de todos los autores. Responde una
    página (`content`, `page`, `size`, `totalElements`, `totalPages`), no un arreglo.
- `llm-service` no tiene hoy ningún scope de `engine-challenge-service` en
  `tpi-system-compose/registry/generated/clients.txt`.
- Mientras tanto, LLM toma la ruta, la audiencia y el scope de `llm.challenges.list-path`,
  `llm.challenges.audience` y `llm.challenges.token-scope` (los valores de abajo son los
  defaults). Si el destino responde `404`, el `503` dice «La lista de desafíos de la cohorte
  todavía no está integrada con Desafíos».

Lo que falta: que el Motor acepte `course_cohort_id` para un token de servicio (o exponga una
ruta por cohorte para servicios) devolviendo todos los estados, y que la plataforma otorgue a
`llm-service` el scope correspondiente en la audiencia `engine-challenge-service`.

## Para qué lo necesita LLM

La pantalla de calibración jerárquica del Workbench muestra todos los desafíos de la cohorte. El
Profesor elige uno y lo calibra. LLM no usa esta lista para decidir elegibilidad, publicación ni
si corresponde calibrar: calibrar o no es decisión del Profesor y no bloquea al desafío.

## Endpoint

```text
GET /api/challenge/course-cohorts/{courseCohortId}/challenges
Authorization: Bearer <token client_credentials de llm-service>
traceparent: <W3C Trace Context>
X-Request-Id: <id de correlación>
```

- Token M2M con audiencia `challenge-service` y scope `challenge.catalog.read`, pedido por
  `llm-service` con `client_credentials` (mismo mecanismo que el de membresía de Cursos).
- `courseCohortId` es el mismo identificador de cohorte que usa Cursos.
- Debe devolver **todos** los desafíos de la cohorte, sin filtrar por estado.

## Respuesta 200

```json
[
  { "id": "00000000-0000-4000-8000-000000000301", "title": "Calculadora de promedios", "status": "PUBLISHED" },
  { "id": "00000000-0000-4000-8000-000000000304", "title": "Juego de adivinanza", "status": "DRAFT" }
]
```

| Campo | Tipo | Descripción |
|---|---|---|
| `id` | UUID | Identificador del desafío (el que LLM usa en `/challenge-calibrations/{id}`) |
| `title` | string | Título visible para el Profesor |
| `status` | string | Estado en Desafíos (p. ej. `PUBLISHED`, `DRAFT`, `ARCHIVED`); LLM lo muestra tal cual |

LLM ignora campos adicionales. Sin paginación por ahora: si Desafíos la necesita, hay que
acordarla (`page`/`size` y un contenedor `items`).

## Errores

LLM trata cualquier fallo de Desafíos (4xx, 5xx, timeout) como indisponibilidad y responde al
Workbench `503` con `ProblemDetail` («Desafíos no está disponible»; si la ruta no existe, «La
lista de desafíos de la cohorte todavía no está integrada con Desafíos»), sin reenviar el cuerpo
del error. Un `403` por scope o audiencia indica una mala configuración de `llm-service`, no un
error del usuario.

## Lo que implementa LLM hoy (laboratorio)

El fake-gateway enruta `/api/challenge/**` a `platform-fixtures`, que sirve una lista fija de 5
desafíos (3 `PUBLISHED`, 1 `DRAFT`, 1 `ARCHIVED`) con exigencia de audiencia y scope. Endpoint
de LLM hacia el Workbench: `GET /api/llm/courses/{courseId}/challenges` (operación
`listCourseChallenges` del OpenAPI).

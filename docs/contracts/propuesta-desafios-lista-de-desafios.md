# Propuesta para Desafíos: lista de desafíos de una cohorte

Estado: **propuesta de LLM, pendiente de confirmar por el equipo de Desafíos.** La ruta, la
audiencia y el scope los definió LLM para poder probar el flujo; si Desafíos implementa otra
cosa, solo cambia el adaptador `GatewayChallengeListClient` de LLM.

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
Workbench `503` con `ProblemDetail` («Desafíos no está disponible»), sin reenviar el cuerpo del
error. Un `403` por scope o audiencia indica una mala configuración de `llm-service`, no un
error del usuario.

## Lo que implementa LLM hoy (laboratorio)

El fake-gateway enruta `/api/challenge/**` a `platform-fixtures`, que sirve una lista fija de 5
desafíos (3 `PUBLISHED`, 1 `DRAFT`, 1 `ARCHIVED`) con exigencia de audiencia y scope. Endpoint
de LLM hacia el Workbench: `GET /api/llm/courses/{courseId}/challenges` (operación
`listCourseChallenges` del OpenAPI).

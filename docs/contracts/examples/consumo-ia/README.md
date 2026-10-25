# Ejemplos de consumo y costo de IA (propuestos)

Respuestas de ejemplo para armar y probar las pantallas de consumo **sin esperar el backend**.
Contrato: [`../../equipos/tema-12-consumo-ia-pantallas.md`](../../equipos/tema-12-consumo-ia-pantallas.md).
Los endpoints están **propuestos**: no figuran en el OpenAPI vigente.

Reglas que todos los ejemplos respetan:

- Dinero **siempre como cadena decimal** (`"0.10"`, `"16.7500"`); nunca número JSON.
- `snake_case` en todo el cable.
- Datos consistentes entre sí: los dominios suman el resumen (5.0000), los alumnos suman lo
  asignado de la bolsa (6.4000 de 10.0000), las semanas suman el mes en curso.
- Identificadores sintéticos; no hay datos reales.

| Archivo | Endpoint | Caso |
|---|---|---|
| `summary.json` | `GET /api/llm/admin/consumption/summary` | éxito |
| `providers.json` | `GET /api/llm/admin/consumption/providers` | éxito (un proveedor `LIVE`, otro `DECLARED_ONLY`) |
| `provider-funds-request.json` | `PUT .../providers/{provider_key}/funds` | cuerpo de la carga |
| `domains.json` | `GET /api/llm/admin/consumption/domains` | éxito, ordenado por costo |
| `domain-detail-tutor.json` | `GET .../domains/tutor` | detalle con modelos y latencia |
| `timeseries-week.json` | `GET .../timeseries?granularity=week` | con semana parcial |
| `timeseries-month-tutor.json` | `GET .../timeseries?granularity=month&domain=tutor` | mes sin consumo con cero |
| `course-students-usage.json` | `GET /api/llm/courses/{id}/ai-consumption/students` | éxito, uso del tutor por alumno (docente o ADMIN) |
| `users-students.json` | `GET .../users?role=STUDENT` | éxito, con `course_pools` |
| `users-professors.json` | `GET .../users?role=PROFESSOR` | éxito |
| `course-budget-put-request.json` | `PUT /api/llm/admin/courses/{id}/ai-budget` | cuerpo |
| `course-budget.json` | `GET /api/llm/courses/{id}/ai-budget` | éxito (y respuesta del `PUT`) |
| `course-students-budget.json` | `GET .../ai-budget/students` | éxito |
| `student-assign-request.json` / `student-assign-response.json` | `PUT .../ai-budget/students/{student_id}` | 0,10 USD |
| `bulk-assign-request.json` | `POST .../ai-budget/students/bulk` | mismo monto a varios |
| `me-budget.json` | `GET /api/llm/me/ai-budget?course_cohort_id=` | éxito |
| `problem-403-forbidden.json` | cualquiera de `/admin/**` | sin rol ADMIN |
| `problem-409-budget-exceeded.json` | asignación | excede la bolsa, con `available_usd` |
| `problem-409-idempotency-conflict.json` | `PUT`/`POST` | clave reutilizada con otro payload |
| `problem-422-below-consumed.json` | asignación | menor a lo consumido, con `minimum_usd` |
| `problem-422-invalid-parameter.json` | lecturas | parámetro inválido |
| `problem-503-dependency-unavailable.json` | `ai-budget` | Courses caído |

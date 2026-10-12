# Decisión: vista de consumo por profesor y por alumno (HU E, tarea E1)

> **Estado: PROPUESTO. Nada de esto está firmado.** Este documento deja por escrito qué muestra la vista
> de consumo por usuario, quién la ve y qué datos personales toca, para que producto y el responsable de
> datos personales la confirmen o la corrijan antes de publicarla. Tarea E1 (Taiga ref 7851) de la HU E
> (ref 7837). Complementa [`2026-10-10-decisiones-consumo-ia-fase-1.md`](2026-10-10-decisiones-consumo-ia-fase-1.md)
> (A1: qué se guarda por llamada) y el contrato de las pantallas
> [`tema-12-consumo-ia-pantallas.md`](../contracts/equipos/tema-12-consumo-ia-pantallas.md).
> No agrega migraciones: lee `llm.ai_call_log` y `llm.student_ai_allocation`, que ya existen.

## Qué se muestra

`GET /api/llm/admin/consumption/users?role=PROFESSOR|STUDENT`, una fila por usuario y curso:

| Campo | Qué es |
|---|---|
| `user_id` | UUID del usuario. El nombre **no** vive en este servicio: lo resuelve el front con Identidad (Tema 01) |
| `course_cohort_id` | Curso-cohorte de la fila |
| `allocated_usd` | Total asignado al alumno en ese curso. Para un profesor es `0.0000`: no se le asigna dinero |
| `consumed_usd`, `remaining_usd` | Consumo estimado y lo asignado menos lo consumido (puede ser negativo) |
| `calls`, `tokens` | Cantidad de llamadas y tokens consumidos |
| `course_pools` | Total, asignado y disponible de cada curso que aparece en la página |

Dinero como cadena decimal en USD con 4 decimales. Paginado, con tope de tamaño. Respeta `include_non_ai`
(por defecto `false`).

## Quién la ve

- **Solo ADMIN.** Un profesor, un alumno o un servicio sin ese rol recibe 403.
- Es una **excepción acotada y documentada** a la regla de que el panel agregado de costos no muestra
  alumnos. El panel agregado (`/summary`, `/providers`, `/domains`, `/timeseries`) sigue sin mostrar a
  nadie.
- El profesor ve el reparto de **sus** cursos por otro endpoint (HU J); no esta vista.

## Qué NO se muestra

Texto de conversaciones, prompts, respuestas, historial, soluciones ni nombres. Tampoco el dominio ni el
modelo de cada llamada por usuario: solo cifras agregadas por usuario y curso.

## Auditoría

Cada consulta deja una fila en `llm.audit_events` (acción `consumption.users.queried`) con quién consultó,
cuándo y con qué filtros (`role`, `course_cohort_id`, `include_non_ai`, página y tamaño). **No** se guarda
el resultado. La auditoría usa la tabla ya existente, con `X-Request-Id` y `traceparent`.

## Cómo se distingue profesor de alumno

`llm.ai_call_log` guarda el usuario de cada llamada pero **no su rol**, y esta etapa no agrega una columna
(sería otra migración con su aprobación). Se deriva así, por curso:

1. Si el usuario tiene dinero asignado en el curso, es **STUDENT** (solo se asigna a alumnos activos).
2. Si no, y tiene alguna llamada del dominio `generator` en ese curso, es **PROFESSOR**.
3. Si no, y tiene llamadas de `tutor`, `agent`, `evaluator`, `personalized_challenge` u
   `open_answer_grader`, es **STUDENT**.
4. Un usuario que solo tiene llamadas de `rag`, `moderation`, `platform` o `unattributed` no aparece en
   ninguna de las dos pestañas: de esas llamadas no se puede deducir el rol.

**Riesgos conocidos de esta heurística**, que producto debe aceptar o rechazar:

- Un profesor que solo usa el tutor aparece como alumno.
- Un alumno que solo consulta el RAG no aparece.
- Cambios de rol dentro de un curso no se reflejan hasta que haya llamadas nuevas.

**Alternativa exacta:** una columna `user_role` en `ai_call_log` que cada llamador completa. Es más
precisa, pero exige migración, tocar la atribución de la etapa 2 y aprobación explícita. No se hace sin
decisión de producto.

## Qué queda fuera de esta etapa

La HU E dice que la vista "cruza los topes de usos y tokens" de las historias de límite de cuota versionado
(ref 371) y de tokens por alumno (ref 6765). **Ambas están en estado Nueva y no existen en el código**, así
que no hay tope contra el cual cruzar. La vista muestra asignado, consumido y restante en USD y los tokens
consumidos; el cruce se agrega cuando esas historias existan.

## Datos personales

El `user_id` es dato personal. Mitigaciones propuestas: acceso solo ADMIN, auditoría de cada consulta,
sin contenido ni nombres, y retención del detalle según A1 (13 meses propuestos; aún **sin proceso que borre
las filas vencidas**).

## Qué debe confirmar quién

| Punto | Estado | Quién confirma |
|---|---|---|
| Que el ADMIN vea consumo por usuario, como excepción acotada | Propuesto | Producto y responsable de datos personales |
| Contenido de la auditoría y su retención | Propuesto | Responsable de datos personales |
| Regla de rol derivada por dominio, con sus riesgos | Propuesto | Producto |
| Alternativa de columna `user_role` (migración) | No se hace sin decisión | Producto |
| Dejar fuera el cruce con las historias ref 371 y 6765 | Propuesto | Producto |

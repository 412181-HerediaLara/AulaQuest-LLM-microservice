# Revisión y aprobación de las preguntas generadas (EP-11 · H03) — 2026-10-03

## Qué entrega la historia

La HU 3 de EP-11 (Taiga ref 4616; tareas ref 4630 a 4636 y 5324) cierra el flujo del generador
teórico que abrieron la H01 (pedido, estado, cola y cupo) y la H02 (generación de las preguntas).
Sobre el borrador que produce un pedido en `READY`, el docente del curso-cohorte ahora:

1. ve cada pregunta con su enunciado, su respuesta u opciones, su dificultad y el fragmento fuente
   con su página;
2. edita el enunciado y la respuesta;
3. descarta la pregunta o la vuelve a dejar pendiente;
4. pide regenerarla con el modelo (hasta 3 veces, siempre sobre el mismo fragmento);
5. aprueba el conjunto: la versión aprobada queda inmutable y un cambio posterior exige abrir una
   versión nueva;
6. y todo lo anterior queda en un registro de auditoría por acción (actor, qué cambió y conteos).

Además de las 8 tareas de las fichas, la historia incluye el **T0** que ninguna ficha estimaba y
que sin él no habría borrador ni demo (decisión D2): el productor real, el modelo simulado
`fake-generator` para la demo y el material en memoria.

El detalle del contrato, los estados y las respuestas está en
[`06-revision-y-aprobacion.md`](../03-capacidades-de-ia/06-revision-y-aprobacion.md). El pedido y su
estado, en [`05-pedido-de-generacion.md`](../03-capacidades-de-ia/05-pedido-de-generacion.md). El
esquema de las preguntas, en
[`04-esquema-preguntas-teoricas.md`](../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md).

## Qué es real y qué es simulado

- **Real y probado contra PostgreSQL:** el borrador y sus preguntas (`generation_drafts`,
  `generation_draft_questions`, migración V52), el registro de revisión
  (`generation_review_events`), editar, descartar, regenerar con tope, aprobar, versiones, el `404`
  único de autorización y los conteos de la aprobación. La regla de autorización es la de la
  historia: revisa **cualquier docente del curso-cohorte**, no solo quien pidió (D1).
- **Productor real y simulado conviven.** El productor real (`QuestionDraftProducer`) usa
  `QuestionGenerationService` y el AI Gateway y guarda el borrador versión 1; el simulado
  (`SimulatedDraftProducer`) sigue siendo el valor por defecto de `llm.generator.jobs.producer`
  (`simulated`), así que todo lo de la H01 se comporta igual. La demo enciende el real (`real`).
- **El material del curso sigue en memoria.** La demo lo carga desde
  `lab/generador-demo/material.json` (`GeneratorDemoMaterialConfiguration`,
  `llm.generator.demo-material.path`); el adaptador del RAG real sigue siendo la historia ref 5362
  (D18).
- **El modelo de la demo es `fake-generator`**, un modelo nuevo de `provider-fake` que recorre el
  AI Gateway real y arma el JSON del tipo pedido a partir del fragmento. Los modelos de tutor y
  evaluador no cambian (D3).

## Decisiones de dominio (D1 a D18)

El usuario aceptó las 18 decisiones el 2026-10-03. Son las que rigen el comportamiento entregado:

| # | Pregunta | Decisión |
|---|---|---|
| D1 | Quién revisa el borrador | Cualquier docente del curso-cohorte, no solo quien pidió. |
| D2 | T0a/T0b/T0c dentro de la historia | Entran: sin ellas no hay borrador ni demo. |
| D3 | Proveedor simulado de la demo | Modelo `fake-generator` nuevo en `provider-fake`. |
| D4 | Productor real vs. simulado | Conviven por `llm.generator.jobs.producer` (`simulated` por defecto). |
| D5 | Regenerar espera al modelo | Sí, sincrónico con el timeout del gateway. |
| D6 | Fragmento de la regeneración | El mismo de la pregunta; conserva la cobertura. |
| D7 | Regeneración inválida | Consume uno de los 3 y la pregunta no cambia. |
| D8 | Preguntas fallidas | Se muestran con `generation_failed`; solo regenerar o descartar. |
| D9 | Qué es "revisada" | Aprobada o descartada explícitamente, una por una. |
| D10 | Conjunto con todas descartadas | No se aprueba: al menos una aprobada. |
| D11 | Fuente retirada al aprobar | `409` con las afectadas; `acknowledge_retired_sources: true` fuerza y registra. |
| D12 | Validación de la edición manual | Solo el esquema, no que el texto esté en el fragmento. |
| D13 | Editar una pregunta ya marcada | Sí, y vuelve a `PENDING`. |
| D14 | Versión nueva | Acción explícita (`POST …/versions`); editar lo aprobado da `409`. |
| D15 | Estado y contador en la versión nueva | Se conservan. |
| D16 | Código del tope de regeneraciones | `409` con `error: regeneration_limit_reached`. |
| D17 | Conteos y métrica | Se guardan en la base y además un contador Micrometer. |
| D18 | RAG real antes de la demo | No llega: la demo usa material en memoria. |

## Dos cambios respecto del plan aprobado

1. **Publicación de rutas en el OpenAPI.** `OpenApiContractTest` exige que toda operación publicada
   tenga un controller detrás, así que las seis rutas de revisión **no** entraron al contrato en la
   tarea del documento (T1). Cada ruta entra en el mismo commit que su controller: cuatro con el
   controller de editar, descartar y regenerar (T3) y dos con el de aprobar y versiones (T4).
2. **Defaults y `CHECK` en la migración V52.** Se conservan `DEFAULT gen_random_uuid()` /
   `DEFAULT now()` y los `CHECK` de valores permitidos en `status`, `review_status` y `action`, al
   estilo de la V50.

Fuera de esos dos cambios, el diseño del plan se ejecutó tal cual. La aserción de
`PgVectorRequiredIT` pasó de "50" a "51", como hace cada migración nueva.

## Demo local

La primera entrega de la historia es una demo local con una página de prueba, como las del tutor y
del evaluador. **Página:** [`lab/generador-demo/index.html`](../../lab/generador-demo/index.html).
**Borde con identidad inyectada:** [`lab/generador-demo/default.conf.template`](../../lab/generador-demo/default.conf.template).
**Compose:** [`compose.generador-demo.yaml`](../../compose.generador-demo.yaml).

### Cómo levantarla

```bash
scripts/up.sh local generador-demo
```

Luego abrir `http://localhost:8092`. El compose enciende `LLM_GENERATOR_JOBS_ENABLED=true`,
`llm.generator.jobs.producer=real`, la ruta del material en memoria y un cupo diario alto. Antes de
usar la página, la sección **1 · Preparar** asigna el modelo `fake-generator` a la función
`generator` (crea la credencial del proveedor fake si falta, registra el despliegue y hace
`PUT /api/llm/model-assignments/generator`): sin esa asignación todo pedido falla con "la función
generator no tiene modelo asignado".

### Cómo bajarla

```bash
scripts/down.sh local generador-demo
```

### Recorrido esperado

1. **Preparar:** asignar `fake-generator` a `generator`; el pill queda en
   `generator → fake-generator`.
2. **Pedir:** pegar el `document_id` de `lab/generador-demo/material.json`, dejar `total_questions`
   y el reparto de tipos/dificultad, y pulsar «Pedir generación» → `202` con `id`. El botón
   «Pedido inválido» muestra el `400 ProblemDetail` con `violations`.
3. **Estado:** sondear hasta `READY`; el borrador se carga solo.
4. **Revisar:** por pregunta, editar el enunciado y la respuesta; aprobar, descartar, volver a
   pendiente y regenerar (con el 4.º intento en `409 regeneration_limit_reached`). «Aprobar todas
   las pendientes» llama pregunta por pregunta; «Aprobar el conjunto» muestra
   `pending_question_ids` o `affected_question_ids` según corresponda, y
   `acknowledge_retired_sources` fuerza la aprobación. «Abrir versión nueva» responde `201` con
   `Location`, y el selector de versión permite releer la anterior.
5. **Bajar** con `scripts/down.sh local generador-demo`.

## Evidencia de la demo (HTTP, ejecutada)

El coordinador levantó el stack con `scripts/up.sh local generador-demo -- -d`, recorrió el flujo
completo **por HTTP** a través del nginx de la demo (`127.0.0.1:8092`), con las mismas llamadas que
hace la página, y después bajó el stack con `scripts/down.sh local generador-demo`. Resultado paso a
paso:

| Paso | Código | Resultado |
|---|---|---|
| registrar despliegue `fake-generator` | `200` | slot 1 |
| asignar `generator → fake-generator` | `200` | — |
| verificar asignación | `200` | coincide |
| pedido inválido | `400` | `{"type": "about:blank", "title": "Bad Request", "status": 400, "detail": "El pedido de generación no es válido", "instance": "/api/llm/v1/courses/22222222-2222-2222-2222-222222222222/generation-requests", "requestId": "demo-4407d90b", "error": "validation_error", "violations": ["La cantidad de pregu…` |
| pedir evaluación teórica | `202` | `{"id": "3685dd4d-8071-4cd0-9860-4be689df1f53", "kind": "THEORY", "status": "PENDING", "total_questions": 15, "created_at": "2026-10-03T13:17:16.254378Z", "attempts": 0}` |
| estado del pedido | `200` | `{"status": "READY", "attempts": 1, "failure_code": null, "failure_detail": null}` |
| ver borrador | `200` | versión 1 `IN_REVIEW`, 15 preguntas, `counts {'pending': 15, 'approved': 0, 'discarded': 0}` |
| tipos generados | — | `{"MULTIPLE_CHOICE": 6, "TRUE_FALSE": 3, "SINGLE_WORD": 3, "ESSAY": 3}` |
| pregunta 1 con respuesta, fragmento y página | — | `{"type": "MULTIPLE_CHOICE", "statement": "¿Una prueba automática ejecuta una parte del código y compara el resultado con lo esperado?", "options": ["Una", "prueba", "automática", "ejecuta"], "correct_option_index": 0, …` · fuente: `{"document_name": "Programación III - Unidad 3 - Excepciones, archivos y pruebas.pdf", "page_number": 2}` · texto: `Una prueba automática ejecuta una parte del código y compara el resultado con lo…` |
| preguntas con `generation_failed` | — | 0 |
| editar pregunta | `200` | `{"statement": "¿Cuál de estas opciones fue editada a mano por el docente en la demo?", "correct_option_index": 1, "edited": true, "review_status": "PENDING"}` |
| edición inválida | `400` | `{"type": "about:blank", "title": "Bad Request", "status": 400, "detail": "La pregunta no cumple el esquema", …` |
| las demás quedaron idénticas tras editar | — | `true` |
| descartar pregunta | `200` | `{"review_status": "DISCARDED"}` |
| las demás quedaron idénticas tras descartar | — | `true` |
| regenerar #1 | `200` | `{"regenerations_used": 1, "regenerations_left": 2, "cambio_el_enunciado": true}` |
| regenerar #2 | `200` | `{"regenerations_used": 2, "regenerations_left": 1, "cambio_el_enunciado": true}` |
| regenerar #3 | `200` | `{"regenerations_used": 3, "regenerations_left": 0, "cambio_el_enunciado": true}` |
| regenerar #4 | `409` | `{"type": "about:blank", "title": "Conflict", "status": 409, "detail": "Se alcanzó el límite de 3 regeneraciones permitidas", …` |
| las demás quedaron idénticas tras regenerar | — | `true` |
| la pregunta no cambió con el 4.º intento | — | `true` |
| aprobar el conjunto con pendientes | `409` | `{"error": "pending_questions", "detail": "No se puede aprobar el borrador con preguntas pendientes"}` · `pending_question_ids`: 14 |
| aprobar todas las pendientes | — | `{"200": 14}` |
| aprobar el conjunto | `200` | `{"status": "APPROVED", "counts": {"pending": 0, "approved": 14, "discarded": 1}, "approved_by": "11111111-1111-1111-1111-111111111111", "approved_at": "2026-10-03T13:17:18.980648780Z"}` |
| editar la versión aprobada | `409` | `{"error": "draft_not_editable", "detail": "La versión 1 del borrador ya fue aprobada y es inmutable"}` |
| abrir versión nueva | `201` | `Location: /api/llm/v1/courses/22222222-2222-2222-2222-222222222222/generation-requests/3685dd4d-8071-4cd0-9860-4be689df1f53/draft?version=2` |
| releer la versión 1 aprobada | `200` | `status APPROVED`, idéntica en preguntas: `true` |
| última versión | `200` | versión 2 `IN_REVIEW`, `counts {'pending': 0, 'approved': 14, 'discarded': 1}` |

### Pendiente

- **Recorrido visual en el navegador: no ejecutado.** Al momento de esta evidencia la extensión de
  Chrome no estaba conectada, así que la página **no** se probó en pantalla. Lo ejecutado y probado
  es el flujo HTTP de la tabla anterior, con las mismas llamadas que hace la página.

## Gate de calidad

Tres `./mvnw verify` completos corridos por el coordinador dieron **BUILD SUCCESS**:

| Commit | Pruebas unitarias | Pruebas de integración | Cobertura de líneas (módulo `app`) |
|---|---|---|---|
| `644073c3` | 1902 | 199 | 96,48 % |
| `31af8e18` | 1965 | 206 | 96,38 % |
| `d35245ce` | 1965 | 220 | gate cumplido |

En los tres: Checkstyle y PMD con 0 violaciones y `All coverage checks have been met`. El gate final
del PR se informa en la descripción del PR.

## Decisiones tomadas durante la ejecución

- Las rutas de revisión entran al OpenAPI en el mismo commit que su controller (`OpenApiContractTest`
  exige que toda operación publicada tenga un controller detrás).
- La migración V52 conserva `DEFAULT` y `CHECK` al estilo de la V50.
- `PgVectorRequiredIT` pasa a esperar la versión 51 como la última migración.
- La prueba del `404` único se hace contra un **borrador real**, en las seis rutas, no solo con
  identificadores inexistentes.

## Observación para la demo

El modelo `fake-generator` arma las opciones de una pregunta de opción múltiple con palabras sueltas
del fragmento. Es válido para el esquema y sirve únicamente para la demo; no produce distractores
plausibles.

## Documentos actualizados

- Este registro y su entrada en [`README.md`](README.md).
- [`05-pedido-de-generacion.md`](../03-capacidades-de-ia/05-pedido-de-generacion.md) (tabla "qué es
  real y qué es simulado").
- [`04-esquema-preguntas-teoricas.md`](../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md)
  (sección "Fuera de esta tarea").
- [`06-revision-y-aprobacion.md`](../03-capacidades-de-ia/06-revision-y-aprobacion.md) (demo local y
  orden de publicación de las rutas).

## Fuentes

- Plan aprobado por el usuario el 2026-10-03 (`docs/plan-h03.md`, archivo sin seguimiento en el
  repo) y las decisiones D1 a D18.
- Contrato: `docs/contracts/llm-service.openapi.yaml`.
- Migración: `app/src/main/resources/db/migration/V52__generation_drafts_and_reviews.sql`.

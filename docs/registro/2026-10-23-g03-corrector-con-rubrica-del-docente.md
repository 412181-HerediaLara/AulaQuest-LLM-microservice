# G03 — El corrector con IA evalúa con la rúbrica del docente

Fecha del registro: 2026-10-23. Fecha de la decisión: 2026-10-23. Épica G03 "Corrector de preguntas
abiertas teóricas" (Taiga ref 7726), LLM-EP12-H02 (ref 7730).

> **Acordado por Discord el 2026-10-23 entre LLM (Tema 07) y Desafíos Teóricos (Tema 04).** El equipo
> de LLM revisó la propuesta completa y dio su **visto bueno total para empezar a implementarla**:
> aprobó las decisiones D1 a D8, la migración, los cambios aditivos de OpenAPI, la actualización de la
> documentación y la redefinición de H02 · T2. Los detalles que aparezcan durante el desarrollo se
> resuelven sobre el caso concreto, sin otra ronda de diseño.

## Decisión anterior

- [`2026-10-22-g03-corrector-similitud-contra-rag.md`](2026-10-22-g03-corrector-similitud-contra-rag.md):
  el camino con IA decidía por similitud coseno de embeddings contra el material, con el modelo juez
  apagado por defecto y sin prompt del docente. Este registro **lo reemplaza**.
- Contrato con Tema 04 hasta la OpenAPI 4.14.0: el camino con IA solo corría sobre lo que las reglas
  sin IA dejaban en duda, y una falla de la IA era indistinguible, para Tema 04, de un curso sin IA.

## Motivo

La cátedra definió que las evaluaciones se configuran con **prompts, rúbricas e instrucciones del
docente**: el profesor decide qué se evalúa y cómo; el sistema ofrece opciones predefinidas y asistencia
a pedido, y nunca bloquea. El script de similitud no cumple ese pedido.

Además, la cátedra fijó reglas que el corrector tiene que respetar:

- una falla técnica nunca cuenta como nota;
- un intento se corrige con el plan que tenía cuando se abrió;
- el resultado dice qué versión de prompt y de modelo lo produjo;
- LLM devuelve un puntaje, nunca nota, XP ni ranking.

## Qué se decidió

| # | Decisión | Detalle |
|---|---|---|
| — | Evaluación con rúbrica | El camino con IA corrige con un modelo generativo y la rúbrica o instrucción del docente. Reemplaza la similitud por embeddings como criterio principal |
| D1 | La rúbrica vive en Teóricos | Clave `grading_instructions` dentro del `criterion` versionado de la pregunta abierta, sin migración. Teóricos la manda en cada pedido |
| D2 | Resultado | Se mantiene `correct` y se suma `score` (0 a 1) opcional |
| D3 | Confirmación del docente | Al principio el docente confirma todas las sugerencias (`needs_review: true`). Asentar sin el docente se evalúa más adelante |
| D4 | Costo | Se registra por el AI Gateway existente (tokens, costo y consumo). La validación de cuotas y costos reales es parte de las pruebas de integración |
| D5 | Rúbricas predefinidas | Versionadas en el código de LLM. Teóricos copia su texto al elegirlas y guarda de cuál salió (`rubric_ref`) |
| D6 | Modelo del corrector | Función propia `OPEN_ANSWER_GRADER`, separada del evaluador del tutor. La asigna un ADMIN, global o por curso (ADR-027). Mientras no tenga modelo, usa el de `EVALUATOR` |
| D7 | Señal de falla técnica | `ai_outcome`: `APPLIED`, `NOT_APPLIED` o `UNAVAILABLE`, sin revelar el motivo. Un `UNAVAILABLE` no se guarda bajo la `Idempotency-Key` y Teóricos nunca lo asienta sin el docente |
| D8 | Versiones | El prompt base de LLM se versiona y se informa (`prompt_version`, `corrector_version`); lo que se congela por intento es la rúbrica del docente |

Lo que sigue vigente del 22/10: todo en Java dentro de `llm-service` (ADR-005), el material del RAG se
busca por enunciado y nunca con la respuesta del alumno, el curso sin IA solo usa reglas, y el
resultado es una sugerencia que el docente confirma.

## Regla vigente

```
Tema 04 → API Gateway → POST /api/llm/v1/courses/{courseCohortId}/open-answer-corrections
  1. Validación, token de servicio e idempotencia
  2. Reglas sin IA: cobertura de términos clave (resultado de respaldo)
  3. Si la cohorte tiene IA, la IA está encendida y la respuesta no es sospechosa:
       modelo    = asignación OPEN_ANSWER_GRADER del curso → global → EVALUATOR
       contexto  = origen del generador ∪ top-K del RAG por enunciado ∪ reference_answer
       prompt    = base versionado + rúbrica del docente + respuesta (como dato)
       resultado = salida estructurada validada                       → ai_outcome APPLIED
     Si no corresponde (curso sin IA, IA apagada, respuesta sospechosa) → ai_outcome NOT_APPLIED
  4. Cualquier falla vuelve al resultado sin IA (200, needs_review)    → ai_outcome UNAVAILABLE
```

Responsabilidades, tal como las confirmó LLM:

- **Teóricos** conserva la versión de la pregunta (con su rúbrica), la sugerencia y la decisión del
  docente.
- **LLM** ejecuta la evaluación y devuelve el resultado estructurado. No decide la nota final ni la XP.

## A definir durante la implementación

Según lo acordado, se resuelven sobre el caso concreto y se informan a Tema 04 por el contrato:

- **Resuelto:** los `review_reason` del camino con rúbrica son `RUBRIC_MET` y `RUBRIC_NOT_MET`.
- **Resuelto:** el camino con IA corre aunque no haya material de referencia, con el enunciado y la
  rúbrica del docente (o la predefinida).
- **Resuelto:** si no se puede confirmar el modo de IA del curso (Cursos no responde), la respuesta es
  `UNAVAILABLE` y no `NOT_APPLIED`: no se sabe si el curso usa IA, así que es una falla y no una
  decisión.
- **Resuelto (L4):** el catálogo de rúbricas predefinidas está en
  [`2026-10-24-g03-rubricas-predefinidas.md`](2026-10-24-g03-rubricas-predefinidas.md): lo llama el
  editor de preguntas del docente por el Gateway.
- **Resuelto (L5):** el asistente de rúbricas está en
  [`2026-10-24-g03-asistente-de-rubricas.md`](2026-10-24-g03-asistente-de-rubricas.md): sincrónico,
  sin migración, lo llama el editor de preguntas del docente por el Gateway.
- **Resuelto (L3):** la búsqueda por enunciado está en
  [`2026-10-23-g03-busqueda-por-enunciado.md`](2026-10-23-g03-busqueda-por-enunciado.md).

## Fuentes

- Acuerdo entre los equipos de LLM y Desafíos Teóricos por Discord, 2026-10-23: respuesta de LLM
  "Propuesta aprobada para avanzar", con D1 a D8 aprobadas.
- Documento de la cátedra "Evaluaciones configurables por desafío" (estado de `develop` al 22/10/2026).
- Propuesta técnica "Corrector de preguntas abiertas con rúbrica del docente" (2026-10-23).

## Documentos V2 corregidos

- [`tema-04-corrector-preguntas-abiertas-propuesta.md`](../contracts/equipos/tema-04-corrector-preguntas-abiertas-propuesta.md):
  camino con rúbrica, campos nuevos, `ai_outcome`, idempotencia de `UNAVAILABLE` y modelo del corrector.
- [`llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml) 4.15.0: campos aditivos del pedido y
  de la respuesta. Las operaciones nuevas (rúbricas predefinidas y asistente) entran con su código.
- [ADR-027](../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md)
  (enmienda del 2026-10-23) y
  [Diseño §17](../02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md#17-modelo-propio-del-corrector-de-preguntas-abiertas-2026-10-23):
  `OPEN_ANSWER_GRADER` asignable, con la migración `V181__open_answer_grader_function.sql`.

## Documentos históricos relacionados

- [`2026-10-22-g03-corrector-similitud-contra-rag.md`](2026-10-22-g03-corrector-similitud-contra-rag.md)
- [`2026-10-16-corrector-preguntas-abiertas-en-alcance.md`](2026-10-16-corrector-preguntas-abiertas-en-alcance.md)
- [`2026-10-20-g03-curso-sin-ia-sin-llm.md`](2026-10-20-g03-curso-sin-ia-sin-llm.md)

## Responsable

Equipos de LLM (Tema 07) y Desafíos Teóricos (Tema 04).

## Evidencia

Sin evidencia de prueba todavía: este registro documenta la decisión. La evidencia será:

- las pruebas de cada fase (evaluador con rúbrica, `ai_outcome`, idempotencia de `UNAVAILABLE`,
  modelo de `OPEN_ANSWER_GRADER`, búsqueda por enunciado);
- el informe de H02 · T2 redefinida, con el set sintético;
- la prueba de punta a punta con Tema 04, incluida una rúbrica editada después de la entrega.

# G03 — El corrector con IA decide por similitud contra el RAG

> **Reemplazado el 2026-10-23** por
> [`2026-10-23-g03-corrector-con-rubrica-del-docente.md`](2026-10-23-g03-corrector-con-rubrica-del-docente.md):
> el camino con IA pasa a evaluar con la rúbrica del docente. Se conserva como decisión anterior.

Fecha del registro: 2026-10-22. Fecha de la decisión: 2026-10-22. Épica G03 "Corrector de preguntas
abiertas teóricas" (Taiga ref 7726), LLM-EP12-H02 (ref 7730) · T2 y T3.

## Decisión anterior

- [`2026-10-16-corrector-preguntas-abiertas-en-alcance.md`](2026-10-16-corrector-preguntas-abiertas-en-alcance.md):
  el camino con IA (H02) combina similitud semántica y, solo en la zona gris, un modelo juez.
- H02, mergeado a `develop` (PR #204): la similitud compara la respuesta solo contra el fragmento que
  respaldó la pregunta en el borrador aprobado del generador (`reference_kind = GENERATOR_SOURCE`).
  Una pregunta sin origen en el generador sale `NO_SUPPORT`.
- Los umbrales de similitud (`accept-similarity = 0.85` y `reject-similarity = 0.6`) son provisorios
  hasta calibrarlos con el conjunto de oro de H02 · T2.

## Motivo

Cambió el criterio sobre cómo se corrigen las preguntas abiertas y se evaluaron dos alternativas:

1. Un **prompt cargado por el docente** que un modelo generativo aplica a cada respuesta.
2. Un **script de similitud**: la respuesta del alumno y el material se convierten en vectores con el
   mismo modelo de embeddings y se comparan por similitud coseno. No hay modelo generativo.

Se eligió la opción 2 porque reutiliza casi todo el camino con IA que ya está en `develop`
(`VectorCosine`, `EmbeddingOpenAnswerSimilarity`, `SimilarityBands`, el plazo y la caída al camino sin
IA). La opción 1 requería, además:

- una tabla o columna nueva para guardar el prompt (migración Flyway);
- un cambio de contrato con Tema 04 o un endpoint para que el docente cargue el prompt;
- defensas contra inyección de prompt y filtración de la solución en un texto libre;
- tokens de un modelo generativo en cada corrección, contra la bolsa del curso (L7).

## Qué se decidió

Acuerdo entre los equipos de LLM (Tema 07) y Desafíos Teóricos (Tema 04) por Discord, 2026-10-22:

| # | Decisión | Detalle |
|---|---|---|
| 1 | Similitud por embeddings | El camino con IA decide por similitud coseno entre la respuesta del alumno y el material del curso. Se descarta el prompt cargado por el docente. |
| 2 | Java dentro de `llm-service` | La técnica del script se implementa en Java, sobre el código existente. No se agrega un servicio ni un script en Python ([ADR-005](../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md#adr-005--java-spring-boot-para-nuestro-servicio)). Los embeddings pasan por el AI Gateway con el modelo de la función `embedding` (`onnx-local`, `multilingual-e5-base`, el mismo que el RAG). |
| 3 | Verificación contra el RAG | Se busca en el RAG de la cohorte **con el enunciado de la pregunta** (`question_statement`, ya obligatorio) y se toman los top-K fragmentos. El material sale de la cohorte del pedido y solo de documentos activos. `reference_kind = STATEMENT_SEARCH`, valor que el contrato ya define: no cambia el OpenAPI. |
| 4 | Nunca buscar con la respuesta del alumno | La búsqueda en el RAG no usa la respuesta. Si se usara, una respuesta correcta a otra pregunta del curso, o un párrafo copiado de cualquier parte del apunte, daría una similitud alta. Se mantiene la regla de H01. |
| 5 | Referencias combinadas | La respuesta se compara contra todas las referencias disponibles y vale la similitud más alta: el fragmento de origen del generador (si la pregunta salió de él), los top-K del RAG buscados por enunciado y la `reference_answer` del docente (si viene en el pedido). |
| 6 | Umbrales medidos con este modelo | No se adoptan los valores genéricos del script (75 % y 55 %): `multilingual-e5` agrupa las similitudes en un rango alto, así que solo valen umbrales medidos con este modelo. **No habrá conjunto de oro de la cátedra**, de modo que H02 · T2 no puede calibrar los umbrales como estaba escrita (ver "Pendiente de definir"). |
| 7 | Sigue siendo una sugerencia | El resultado sigue siendo una sugerencia binaria (`correct`) y el docente decide la nota. Lo que cae en la zona gris va a revisión docente (`needs_review: true`). |
| 8 | Cursos sin IA sin cambios | Se mantiene [`2026-10-20-g03-curso-sin-ia-sin-llm.md`](2026-10-20-g03-curso-sin-ia-sin-llm.md): en una cohorte sin IA no se calculan embeddings, ni siquiera locales, y corre solo el camino sin IA (reglas de términos clave). |
| 9 | Juez apagado por defecto | El modelo juez de la zona gris queda detrás de un interruptor de configuración, **apagado por defecto**. Apagado, la zona gris va directo al docente y el corrector no llama a ningún modelo generativo. El código del juez no se borra: encenderlo no requiere un PR. |
| 10 | Nuevo `review_reason`: `SEMANTIC_UNCERTAIN` | Con el juez apagado, la zona gris responde `correct: false`, `needs_review: true` y `review_reason = SEMANTIC_UNCERTAIN`. No se reutiliza `PARTIAL_COVERAGE` porque es del camino sin IA, ni `JUDGED_LOW_CONFIDENCE` porque diría que hubo juez. Es un cambio **aditivo** del OpenAPI (versión menor): el cliente de Tema 04 ya muestra un motivo desconocido como "revisar", nunca lo toma como correcto y lo guarda tal como llegó. Tema 04 lo suma a su lista para mostrar un texto propio. |

**Fuera de alcance:** detectar respuestas que niegan el material ("sí guarda estado" frente a "no
guarda estado") con un clasificador NLI local (*cross-encoder*). Sumarlo requiere otro modelo y
posiblemente una dependencia nueva. Queda como mejora futura, con su propia aprobación.

## Regla vigente

```
Tema 04 → API Gateway → POST /api/llm/v1/courses/{courseCohortId}/open-answer-corrections
  1. Validación, token de servicio e idempotencia (sin cambios)
  2. Reglas sin IA: cobertura de términos clave (sin cambios)
  3. Si quedó en duda y la cohorte tiene IA y bolsa disponible:
       referencias = origen del generador ∪ top-K del RAG por enunciado ∪ reference_answer
       similitud   = máximo coseno de la respuesta contra cada referencia
       ≥ aceptación → SEMANTIC_MATCH · < rechazo → SEMANTIC_MISMATCH
       en el medio → SEMANTIC_UNCERTAIN (juez apagado) o juez (si se enciende)
  4. Cualquier falla vuelve al resultado sin IA (200 con needs_review)
```

## Aviso a Tema 04

La configuración `app.correction.handoff.auto-promote-reasons` de Tema 04 solo deja que el sistema
asiente una sugerencia sin el docente cuando el motivo es `JUDGED_CONFIDENT`. Con el juez apagado ese
motivo no se produce, así que **ninguna sugerencia se asienta sola: todas esperan al docente**. Se
recomienda no sumar `SEMANTIC_MATCH` a esa lista mientras los umbrales no estén validados contra
correcciones de docentes. La decisión es de Tema 04.

## Pendiente de definir

- **Cómo se fijan los umbrales sin conjunto de oro.** La cátedra no va a proveer respuestas corregidas
  a mano, así que el alcance de H02 · T2 tiene que redefinirse. Mientras tanto rigen los valores
  provisorios (`0.85` y `0.6`), con la revisión docente obligatoria como resguardo.

## Fuentes

- Acuerdo entre los equipos de LLM y Desafíos Teóricos por Discord, 2026-10-22.
- Épica G03 (Taiga ref 7726) y LLM-EP12-H02 (ref 7730), tareas T2 (calibración con el conjunto de
  oro) y T3 (similitud contra los fragmentos que entrega la búsqueda vectorial del RAG).
- Contrato del corrector:
  [`tema-04-corrector-preguntas-abiertas-propuesta.md`](../contracts/equipos/tema-04-corrector-preguntas-abiertas-propuesta.md)
  y `llm-service.openapi.yaml`.

## Documentos V2 corregidos

Ninguno todavía. Cuando se implemente, se actualizarán el contrato del corrector (cómo se obtiene el
material con `STATEMENT_SEARCH` y el motivo `SEMANTIC_UNCERTAIN`), `llm-service.openapi.yaml` (versión
menor) y el comentario de umbrales provisorios de `SimilarityBands` y `application.yml`.

## Responsable

Equipos de LLM (Tema 07) y Desafíos Teóricos (Tema 04).

## Evidencia

Sin evidencia de prueba todavía: este registro documenta la decisión. La evidencia será el informe de
calibración de H02 · T2, según se redefina, y las pruebas del flujo de punta a punta: paráfrasis aceptada, respuesta ajena rechazada, zona gris a revisión, validación 400 y caída
al camino sin IA ante una falla de embeddings.

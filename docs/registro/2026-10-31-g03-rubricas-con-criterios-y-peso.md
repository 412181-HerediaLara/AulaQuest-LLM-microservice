# G03 — La rúbrica de una pregunta abierta pasa a criterios con nombre, descripción y peso

Fecha del registro: 2026-10-31. Fecha de la decisión: 2026-10-31. Épica G03 "Corrector de preguntas
abiertas teóricas" (Taiga ref 7726), LLM-EP12-H02 (ref 7730), con impacto en Teóricos G04-HU91.

> **Decidido el 2026-10-31 por el responsable de ambos servicios (LLM, Tema 07, y Desafíos Teóricos,
> Tema 04).** El aviso al resto del equipo va por Discord. Es un cambio **aditivo** del contrato de la
> corrección: una pregunta sin criterios sigue funcionando como hasta ahora.

## Decisión anterior

- [`2026-10-23-g03-corrector-con-rubrica-del-docente.md`](2026-10-23-g03-corrector-con-rubrica-del-docente.md),
  D1 y D5: la rúbrica del docente es **un solo texto libre** (`grading_instructions`, hasta 4000
  caracteres) dentro del `criterion` versionado de la pregunta, y las rúbricas predefinidas son textos
  versionados en el código de LLM que se copian a la pregunta. El modelo devuelve `correct`, `score` y
  `justification` de una vez. Ese registro **sigue vigente**; este le suma la forma estructurada.

## Motivo

- El docente tiene que poder armar la rúbrica **igual que en la corrección de prácticos**: varios
  criterios, cada uno con **nombre, descripción y peso**, con pesos que suman 100
  (`RubricAuthoringDtos.DimensionRequest` y `DimensionDraft`).
- El texto libre no deja ver cuánto vale cada parte ni por qué la respuesta sacó ese puntaje.
- El docente quiere **guardar rúbricas y reutilizarlas** en otras preguntas, en lugar de reescribirlas.

## Qué se decidió

| # | Decisión | Detalle |
|---|---|---|
| R1 | Criterios en la pregunta | El `criterion` de la pregunta abierta suma `criteria`: de 1 a 10 criterios `{ key, name, description, weight }`. `key` con letras minúsculas, dígitos y `_` (hasta 40) y única (la genera el editor a partir del nombre), `name` y `description` obligatorios, `weight` mayor que 0 y hasta 100, con decimales, y la suma exacta es 100 (las mismas reglas que prácticos). Vive en Teóricos, en el mismo `criterion` versionado, **sin migración** |
| R2 | Topes de largo | `name` hasta 100 caracteres, `description` hasta 1000, y la suma de todos los nombres, descripciones y `grading_instructions` hasta 4000 (el tope actual de `grading_instructions`). En code points, iguales en LLM y Teóricos |
| R3 | Texto libre junto con criterios | Si la pregunta trae `criteria` y también `grading_instructions`, el texto se manda al modelo como **instrucción general** para todos los criterios (por ejemplo, "no penalizar la ortografía"). Sin `criteria`, todo sigue igual que el 23/10 |
| R4 | Puntaje por criterio | El modelo puntúa cada criterio de 0 a 1 con su justificación. **No recibe los pesos**: el total lo calcula LLM en código, `score = Σ (weight × score_criterio) / 100`. La respuesta suma el desglose `criteria_scores` |
| R5 | Cuándo es correcta | El total se redondea a un decimal (mitad hacia arriba: 0,55 → 0,6; 0,54 → 0,5) **solo para decidir**: `correct = total redondeado ≥ 0,6`, o sea total ≥ 0,55. El umbral 0,6 es configurable. El `score` viaja **sin redondear** y es el que usa Teóricos para la nota sugerida (0,73 sugiere el 73 % del máximo). La cuenta se hace en decimal exacto, para que 0,55 no quede en 0,5499… |
| R6 | Rúbricas guardadas | La biblioteca de rúbricas reutilizables vive en **Teóricos**, por curso y dentro de su organización: cualquier docente del curso la ve y la carga. Al elegirla, sus criterios **se copian** a la pregunta (como las predefinidas, D5), así que editarla después no cambia las preguntas que ya la usan. Necesita migración en Teóricos, que se aprueba aparte |
| R7 | Versiones | Con criterios, el prompt es `open-answer-rubric-v2` y la versión del corrector `open-answer-ai-v3`. Sin criterios siguen `open-answer-rubric-v1` y `open-answer-ai-v2` |

## Regla vigente

```
Tema 04 → API Gateway → POST /api/llm/v1/courses/{courseCohortId}/open-answer-corrections
  ... (pasos 1 y 2 sin cambios)
  3. Camino con IA:
       sin criteria → prompt v1 con grading_instructions (o la predefinida)       (igual que el 23/10)
       con criteria → prompt v2: un bloque por criterio (nombre y descripción, sin peso)
                      + grading_instructions como instrucción general, si viene
                      modelo devuelve { key, score 0–1, justification } por criterio
                      LLM valida que estén todas las key, sin extras, con score en [0, 1]
                      score   = Σ weight × score_criterio / 100              (sin redondear)
                      correct = redondear(score, 1 decimal, mitad arriba) ≥ 0,6
                      → ai_outcome APPLIED con criteria_scores
       salida del modelo inválida o incompleta → ai_outcome UNAVAILABLE      (igual que hoy)
```

Responsabilidades:

- **Teóricos** guarda los criterios en la versión de la pregunta, valida las mismas reglas que LLM, los
  manda en cada pedido, guarda el desglose en la sugerencia, se lo muestra al docente y mantiene la
  biblioteca de rúbricas guardadas.
- **LLM** valida los criterios, evalúa cada uno, calcula el total y decide `correct`. No guarda
  rúbricas ni decide la nota final.

## Fuentes

- Pedido del responsable de LLM y Teóricos, 2026-10-31: "colocar nombre, descripción y un peso a esa
  rúbrica, tal y como lo hace la corrección de prácticos", más de una rúbrica por pregunta y rúbricas
  guardadas para futuros usos.
- Decisiones del mismo día sobre el umbral (0,6 con redondeo a un decimal, solo para decidir), el texto
  libre, los topes y la ubicación de la biblioteca.
- Plan de trabajo local `plan-rubricas-con-peso.md` (no versionado).

## Documentos V2 corregidos

- [`tema-04-corrector-preguntas-abiertas-propuesta.md`](../contracts/equipos/tema-04-corrector-preguntas-abiertas-propuesta.md):
  `criteria` en el pedido, `criteria_scores` en la respuesta, regla de `correct` con criterios y reglas
  para Tema 04.
- [`llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml): los campos aditivos entran con su
  código, en la próxima versión minor (4.36.0 si nadie la toma antes).

## Documentos históricos relacionados

- [`2026-10-23-g03-corrector-con-rubrica-del-docente.md`](2026-10-23-g03-corrector-con-rubrica-del-docente.md)
- [`2026-10-24-g03-rubricas-predefinidas.md`](2026-10-24-g03-rubricas-predefinidas.md)
- [`2026-10-24-g03-asistente-de-rubricas.md`](2026-10-24-g03-asistente-de-rubricas.md)

## Responsable

Equipos de LLM (Tema 07) y Desafíos Teóricos (Tema 04).

## Evidencia

Sin evidencia de prueba todavía: este registro documenta la decisión. La evidencia será:

- en LLM, las pruebas de validación de `criteria` (suma distinta de 100, más de 10, `key` repetida,
  peso 0, topes), del cálculo ponderado y del umbral (0,549 → incorrecta, 0,55 → correcta), de la
  salida incompleta del modelo (`UNAVAILABLE`) y de compatibilidad (pedido sin `criteria` igual que
  antes), más el caso nuevo en el IT de contrato con Teóricos;
- en Teóricos, la validación del `criterion`, el pedido con `criteria`, el desglose en la cola del
  docente y la biblioteca de rúbricas guardadas.

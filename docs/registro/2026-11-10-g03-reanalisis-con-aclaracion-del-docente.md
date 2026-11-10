# G03 — El re-análisis de la sugerencia acepta una aclaración del docente

Fecha del registro: 2026-11-10. Fecha de la decisión: 2026-11-09. Épica G03 "Corrector de preguntas
abiertas teóricas", LLM-EP12-H02 (camino con IA), con impacto en la cola de corrección manual de
Teóricos (Tema 04). Responsable: Agustín Nicolás Sánchez García, responsable de ambos servicios.
Rama: `feature/correccion-abierta-contexto-docente` (PR #461).

> Es un cambio **aditivo** del contrato de la corrección (OpenAPI 4.69.0): quien no manda el campo
> nuevo sigue exactamente igual.

## Decisión anterior

- [`2026-10-23-g03-corrector-con-rubrica-del-docente.md`](2026-10-23-g03-corrector-con-rubrica-del-docente.md):
  el camino con IA evalúa con la rúbrica del docente (`grading_instructions`) y, desde la 4.36.0, con sus
  criterios con peso. El pedido no tenía forma de llevar una aclaración puntual para **una** corrección.
- [`2026-11-03-g03-corrector-sin-ia-por-pregunta.md`](2026-11-03-g03-corrector-sin-ia-por-pregunta.md):
  `ai_correction: false` corrige solo sin IA. Sigue vigente.

## Motivo

- En la cola de corrección manual de Teóricos, el docente va a poder pedir un nuevo análisis de la
  sugerencia de IA de una respuesta abierta, con o sin una aclaración propia ("tené en cuenta que el
  enunciado pedía solo dos ejemplos"). Teóricos registra el pedido y un barrido llama a la corrección con
  una `Idempotency-Key` nueva por cada re-análisis.
- Sin un campo propio, la aclaración solo podía viajar mezclada con la rúbrica, que es fija por intento
  (vive en el `criterion` versionado de la pregunta) y no debe cambiar por una corrección puntual.

## Qué se decidió

| # | Decisión | Detalle |
|---|---|---|
| C1 | Campo nuevo | `POST /v1/courses/{courseCohortId}/open-answer-corrections` acepta `teacher_context` (string, opcional). OpenAPI 4.69.0, aditivo |
| C2 | Validación | Se recorta; vacía o en blanco equivale a no mandarla. Más de 1000 code points después de recortar es `400`, sin repetir el texto y sin reservar la clave |
| C3 | Solo con IA | Con `ai_correction: false` se ignora sin validarla. Llega al modelo en su propia etiqueta `<contexto_docente>`, después de la rúbrica, neutralizada como texto no confiable (`UntrustedText`). La capa base suma una regla solo cuando hay aclaración: orienta qué mirar, pero no cambia las reglas, el formato ni el rango del puntaje |
| C4 | Sin el campo | El prompt queda byte a byte igual y `prompt_version` no cambia |
| C5 | Privacidad | No vuelve en la respuesta, no se guarda en el registro de idempotencia y no se escribe en logs |
| C6 | Idempotencia | Entra en el fingerprint **normalizada como en C2 y C3** (ajustado tras la revisión del PR #461): otra aclaración es otro pedido (`idempotency_key_reused`), pero una que solo difiere en los espacios de los bordes, una en blanco frente a ninguna, o cualquiera con `ai_correction: false`, son el mismo pedido. Sin el campo, el JSON del fingerprint es idéntico al de antes (`@JsonInclude(NON_EMPTY)`), así un reintento de un pedido viejo no cambia de resultado |

## Regla vigente

```
teacher_context ausente / vacío / en blanco -> la corrección de siempre (mismo prompt, misma huella)
teacher_context con texto + camino con IA   -> el juez la recibe en <contexto_docente>, recortada
teacher_context + ai_correction: false      -> se ignora (ni se valida ni cuenta para la huella)
```

## Documentos corregidos

- [`docs/contracts/llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml) 4.69.0.
- [`docs/contracts/equipos/tema-04-corrector-preguntas-abiertas-propuesta.md`](../contracts/equipos/tema-04-corrector-preguntas-abiertas-propuesta.md):
  encabezado de actualizaciones, sección 4.2 (campo), 4.5 (idempotencia) y 8 (evolución).

## Código

- `OpenAnswerCorrectionRequest`, `OpenAnswerCorrectionCommand`, `CorrectionCommandValidator`,
  `OpenAnswerCorrectionService` (fingerprint sobre el pedido normalizado), `AiCorrectionRefiner`,
  `OpenAnswerJudgePort.withTeacherContext`, `GatewayOpenAnswerJudge`, `CriteriaJudgePrompt`,
  `JudgePromptText`, `UntrustedText`.

## Evidencia de prueba

- `GatewayOpenAnswerJudgeTeacherContextTest`: prompts sin aclaración iguales a los de hoy, la etiqueta en
  su lugar, intentos de abrir o cerrar etiquetas neutralizados, la aclaración en las variantes con key
  personal y la copia de `withTeacherContext` con todo el estado del juez.
- `CorrectionCommandValidatorTest`, `AiCorrectionRefinerTest`, `OpenAnswerCorrectionControllerTest`
  (200 con el campo, 400 con más de 1000 caracteres sin reservar la clave).
- `OpenAnswerCorrectionServiceTest`: llega recortada, la huella con y sin aclaración, la normalización
  de C6 (en blanco, espacios de los bordes, IA apagada) y el reintento con la misma clave que solo cambia
  espacios devuelve la respuesta guardada sin volver a llamar al modelo.
- `OpenAnswerCorrectionAiIT` (Postgres real): misma clave y mismo cuerpo repiten la respuesta; con otra
  aclaración o sin ella, `idempotency_key_reused`.

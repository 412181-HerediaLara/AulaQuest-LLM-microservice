# G03 — Una pregunta con la IA apagada recibe la sugerencia sin IA

Fecha del registro: 2026-11-03. Fecha de la decisión: 2026-11-03. Épica G03 "Corrector de preguntas
abiertas teóricas" (Taiga ref 7726), LLM-EP12-H01, con impacto en Teóricos G04-HU91 y HU123.

> **Decidido el 2026-11-03 por el responsable de ambos servicios (LLM, Tema 07, y Desafíos Teóricos,
> Tema 04).** Es un cambio **aditivo** del contrato de la corrección: quien no manda el campo nuevo
> sigue igual.

## Decisión anterior

- HU123 de Teóricos: la marca `ai_correction` de cada pregunta decidía **si** se pedía la sugerencia.
  Apagada, la respuesta quedaba `NO_ORIGIN` y Teóricos no llamaba a LLM.
- [`2026-10-23-g03-corrector-con-rubrica-del-docente.md`](2026-10-23-g03-corrector-con-rubrica-del-docente.md):
  en LLM, el camino con IA lo decide el modo del curso (`ai_enabled` y calibración aprobada). Sigue
  vigente.

## Motivo

- Probado en el servidor el 2026-11-03: una pregunta con la IA apagada, tanto en un curso con IA como
  en uno sin IA, llegaba al docente **sin ninguna sugerencia**, ni la de cobertura de términos, que no
  usa ningún modelo.
- El corrector sin IA vive en LLM y solo corre si Teóricos lo llama. El pedido no tenía forma de decir
  "esta pregunta, sin IA": si Teóricos llamaba igual, un curso con IA corregía con IA y gastaba aunque
  el docente la hubiera apagado.

## Qué se decidió

| # | Decisión | Detalle |
|---|---|---|
| S1 | Campo nuevo | `POST /v1/courses/{courseCohortId}/open-answer-corrections` acepta `ai_correction` (booleano, opcional). OpenAPI 4.48.0, aditivo |
| S2 | `false` | Corrección solo sin IA: no se consulta el modo del curso, no se llama al juez ni a embeddings (la búsqueda por enunciado es léxica). Sale `correction_path = NO_AI`, `ai_outcome = NOT_APPLIED`, `needs_review = true`, y se guarda bajo la clave como cualquier resultado |
| S3 | Ausente o `true` | Igual que antes: decide el modo del curso |
| S4 | Fingerprint | Sin el campo, el JSON del fingerprint de idempotencia es idéntico al de antes (`@JsonInclude(NON_NULL)` en el componente), así un reintento de un pedido viejo no responde `422 idempotency_key_reused` |
| S5 | Teóricos | Pide la sugerencia con la marca apagada también, si tiene a quién pedirla (origen del generador o cohorte de curso), mandando `ai_correction: false`. Con la marca encendida el campo no viaja. Sin ninguna cohorte sigue `NO_ORIGIN` |
| S6 | Nota | La sugerencia sin IA nunca se asienta sola: `SuggestionPromotionPolicy` de Teóricos exige `ai_outcome = APPLIED`. El docente confirma siempre |

## Regla vigente

```
ai_correction == false  -> solo sin IA (cobertura de términos), sin gasto de IA
ai_correction ausente/true -> AI_ENABLED: rúbrica con IA; NO_AI: sin IA; UNKNOWN o falla: UNAVAILABLE
```

## Código

- LLM: `OpenAnswerCorrectionRequest`, `OpenAnswerCorrectionCommand.aiRequested()`,
  `OpenAnswerCorrectionService.evaluate`, `ReferenceMaterialService.referenceFor(..., aiRequested)`.
- Teóricos: `CorrectionSuggestionService.prepare`, `ManualCorrectionRepository.SuggestionSource.aiCorrection`,
  `OpenAnswerCorrectionBody`, `dtos.llm.OpenAnswerCorrectionRequest`.

## Evidencia de prueba

- LLM: `OpenAnswerCorrectionServiceTest`, `ReferenceMaterialServiceTest`, `OpenAnswerCorrectionControllerTest`
  (200 con `ai_correction: false`, 400 con un valor no booleano), `CorrectionCommandValidatorTest` y los
  tests de contrato (`ContractCoherenceTest`, `SnakeCaseHttpContractTest`).
- Teóricos: `CorrectionSuggestionServiceTest`, `CorrectionSuggestionPostgresTest` (Postgres real),
  `LlmCorrectionClientTest` (el campo en el cable), `OpenAnswerCorrectionToStringTest`.

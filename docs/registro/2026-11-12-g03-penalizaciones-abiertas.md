# Penalizaciones en la corrección de preguntas abiertas

Fecha: 2026-11-12. OpenAPI 4.79.0 -> 4.80.0 (aditivo). Sin migración.

## Qué cambia
`POST /v1/courses/{courseCohortId}/open-answer-corrections` acepta `penalties`: reglas del docente que, si la
respuesta no las cumple, descuentan un porcentaje de la pregunta del puntaje que dio la rúbrica. Es la misma
mecánica que los criterios con peso (registro 2026-10-31), pero para restar en vez de puntuar.

## Decisiones del usuario
D1. El porcentaje de una penalización es sobre el **total de la pregunta**, no sobre lo obtenido.
D2. Descuento parcial: el modelo devuelve `breach` de 0 (cumple) a 1 (no cumple nada); descuento = `weight/100 × breach`.
D3. Funcionan con o sin criterios: rúbrica de texto propia, predefinida (`rubric_ref`), la por defecto, o `criteria`.
    Los criterios con peso siguen siendo opcionales.
D4. `correct` se decide sobre el **neto**.
D5. Sin IA no se aplican. Como `criteria`, se validan aunque `ai_correction` sea false y entran a la huella de
idempotencia igual (a diferencia de `teacher_context`, que con la IA apagada se ignora y no se valida).
Neto: `score = max(0, rubric_score − Σ deduction)`, en `BigDecimal`; nunca negativo.

## Reglas
De 1 a 10 (vacía = ausente). `key` `[\p{Ll}\p{Nd}_]{1,40}`, única entre penalizaciones y distinta de toda clave de
`criteria`. `name` (hasta 100) y `description` (hasta 1000) obligatorios, en code points. `weight` en (0, 100];
la suma no pasa de 100. Sus textos cuentan en el tope conjunto de 4000 con `criteria` y `grading_instructions`.
Una inválida es 400 con su ruta (`penalties[i].weight`). Dominio: `GradingPenalties`, `GradingPenalty`, `PenaltyScore`.

## Prompt
El modelo ve cada penalización en una etiqueta `<penalizacion clave="...">` (nombre y regla, sin peso), neutralizada
como las de criterio y referencia. La capa base suma una regla: las penalizaciones no cambian cómo se puntúa la
rúbrica y la salida suma `penalties: [{key, breach, justification}]`, una por regla, sin faltantes ni extras (si no,
salida inválida: `UNAVAILABLE`). Versiones: `open-answer-rubric-v1-p1` (texto) y `open-answer-rubric-v2-p1`
(criterios). Sin penalizaciones, prompt, `prompt_version`, huella de idempotencia y respuesta quedan como antes.

`correct`: con penalizaciones, `meets(neto, umbral)` siempre, con criterios o con la rúbrica de texto (propia,
predefinida o la por defecto), con el umbral `llm.open-answer.ai.criteria.correct-threshold` (0.6) y el neto
redondeado a un decimal. Con la rúbrica de texto el veredicto del modelo no sobrevive al descuento: si dijo
`correct=true` con 0,5 y una penalización baja el neto a 0,2, la sugerencia sale incorrecta. `review_reason`
(`RUBRIC_MET`/`RUBRIC_NOT_MET`) sale de ese `correct`. Sin penalizaciones nada cambia: v1 sigue con el veredicto del
modelo y v2 con el total contra el umbral.

## Respuesta
Con `ai_outcome` APPLIED y penalizaciones: `score` es el neto, `rubric_score` el de la rúbrica y `penalty_scores`
`[{key, name, weight, breach, deduction, justification}]` en el orden del pedido. Se guarda con el resultado bajo la
clave de idempotencia (JSON), así que no hace falta migración; una respuesta guardada antes se lee sin esos campos.

## Riesgos residuales
1. Tema 04 (Teóricos) tiene que mandar `penalties` y leer `rubric_score`/`penalty_scores` (rama propia, en paralelo).
2. Verificación con un modelo real pendiente: los tests usan respuestas fijas y el proveedor fake responde
   `breach: 0` para cada penalización.
3. `corrector_version` no cambia (`open-answer-ai-v2`/`-v3`); la diferencia queda en `prompt_version`.

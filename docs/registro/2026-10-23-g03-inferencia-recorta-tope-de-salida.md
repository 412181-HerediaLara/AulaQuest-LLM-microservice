# G03 — La inferencia de prácticos recorta `max_output_tokens` en vez de rechazarlo

Fecha: 2026-10-23. Épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `fix/inferencia-recortar-max-output-tokens` (desde `develop` `ae3b007a5`).

## Decisión anterior

`InferenceRequestReader` rechazaba con **400 `validation_error`** («execution exceeds the current policy») un
`execution.max_output_tokens` mayor que `llm.evaluation.max-output-tokens` (2048 por defecto). Eso contradecía el
contrato: la OpenAPI y el registro [g03-inferencia-practical-grader](2026-10-22-g03-inferencia-practical-grader.md)
dicen que se usa el menor entre lo pedido y el tope del servicio.

## Motivo

El 2026-10-23 Desafíos Prácticos llamó por primera vez al endpoint con `max_output_tokens: 4000` y `timeout_ms: 15000`
(el ejemplo de su documento de contrato) y recibió 400. El tope es configuración y no contrato: Practical no puede
conocerlo, así que no puede ser motivo de rechazo.

## Regla vigente

1. `max_output_tokens` mayor que el tope se **recorta** al tope y el pedido se acepta (202). Sin el campo, sigue
   valiendo `null` y el worker usa el tope.
2. El valor recortado es el que se guarda con la operación; el worker vuelve a acotarlo con el tope vigente al
   despachar (`PracticalInferenceLimits.outputTokens`), igual que antes.
3. Siguen siendo 400: un valor no entero, menor que 1 o mayor que `Integer.MAX_VALUE`, y un `timeout_ms` mayor que
   `llm.inference.practical.max-timeout` (60 s). El mensaje de este último pasa a «timeout_ms exceeds the current
   policy».
4. Si la salida llega al tope, la operación termina en `OUTPUT_TRUNCATED`, como hasta ahora.

## Contratos y base de datos

Sin cambios en OpenAPI (ya decía esto), AsyncAPI, `pom.xml` ni migraciones.

## Evidencia

- `InferenceRequestReaderTest`: 4000 con tope 2000 se lee como 2000; el tope exacto y uno menor no cambian. Se quitó
  la aserción que exigía el 400 para 2001, que fijaba el defecto.
- `GatewayPracticalGraderModelTest`: `admits(tokens, timeout)` pasa a `admitsTimeout(timeout)`.
- `PracticalInferenceIT`: el cuerpo de Practical (4000 tokens, 15 s) contra un tope de 5 da 202, la operación se
  guarda con `max_output_tokens` 5 y termina `COMPLETED` con una sola llamada al modelo.
- Sobre `b5136d979` (con `develop` mergeado): las tres clases, 19/19; `git diff --check`, Checkstyle y PMD
  sin fallas. `./mvnw verify` completo no se repitió en esa revisión.

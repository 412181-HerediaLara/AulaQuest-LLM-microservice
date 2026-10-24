# SPI de proveedores: motivo de fin y razonamiento (Gemini como evaluador)

Fecha: 2026-10-24. Rama: `feature/spi-finish-reason-gemini-evaluador` (desde `origin/develop` 738f80b48).
Sin migraciones, sin cambios de contrato OpenAPI/AsyncAPI y sin dependencias nuevas en `pom.xml`.

## Problema

Para usar Gemini como `EVALUATOR` y `PRACTICAL_GRADER` faltaban tres cosas. El adapter de Gemini ya descartaba
las partes `thought` y cortaba `SAFETY`/`RECITATION`, pero:

1. No leía `usageMetadata.thoughtsTokenCount`. Gemini cobra el razonamiento como salida, pero no lo cuenta en
   `candidatesTokenCount`, así que el costo registrado quedaba por debajo del real.
2. No leía `finishReason=MAX_TOKENS`. El evaluador recibía un JSON cortado y lo difería como inválido sin decir
   por qué. Si el razonamiento se gastaba todo el tope, la llamada fallaba con `EMPTY_RESPONSE` y no se cobraba.
3. Ningún proveedor usaba `InferenceSettings.structuredJson`, y el runtime lo mandaba siempre en `false`.

## Regla vigente

**SPI (`provider-spi`), patrón Adapter.** Cada proveedor traduce su respuesta a un formato común:

- `ProviderReply` suma `FinishReason finishReason` (`STOP`, `LENGTH`, `BLOCKED`, `UNKNOWN`) y queda en 6
  componentes. Si llega `null`, queda `UNKNOWN`.
- `ProviderReply.ReportedUsage` suma `Integer reasoningTokens` y queda en 3 componentes. Es la parte de la
  salida que fue razonamiento y **ya está incluida en `outputTokens`**, que es la salida que se factura.
  Es el mismo criterio que usa OpenAI con `completion_tokens`.
- Los constructores anteriores (4 y 5 argumentos de `ProviderReply`, 2 de `ReportedUsage`) se mantienen y
  devuelven `UNKNOWN`/`null`: los adapters `fake` y `onnx-local` no cambian.

**Gemini.**

| `finishReason` de Gemini | SPI |
|---|---|
| `STOP` | `STOP` |
| `MAX_TOKENS` | `LENGTH` |
| `SAFETY`, `RECITATION` | se rechaza con `CONTENT_BLOCKED`, como antes |
| otro o ausente | `UNKNOWN` |

- La salida facturable es `candidatesTokenCount + thoughtsTokenCount`. Si falta `candidatesTokenCount`, se
  usa solo el razonamiento.
- Un `MAX_TOKENS` sin texto visible (todo fue razonamiento) ya no falla con `EMPTY_RESPONSE`: sale vacío con
  `LENGTH`, así se cobra y se diagnostica como truncado. Un vacío sin corte sigue siendo `EMPTY_RESPONSE`.
- Con `structuredJson=true` se envía `generationConfig.responseMimeType=application/json`. Gemini ahora
  declara `structuredJson=true` en sus capacidades.

**OpenAI-compatible y Anthropic (mínimo).**

- OpenAI: `finish_reason` `stop` pasa a `STOP`, `length` a `LENGTH`, `content_filter` a `BLOCKED`.
- Anthropic: `stop_reason` `end_turn`/`stop_sequence` pasan a `STOP`, `max_tokens` a `LENGTH`, `refusal` a `BLOCKED`.
- Cualquier otro valor, o la falta del campo, queda `UNKNOWN`.
- No leen el razonamiento, porque esa salida ya viene incluida en el conteo de salida.

**App.**

- `LangChain4jModelAdapter` manda `structuredJson=true` solo para `EVALUATOR`. Copia el motivo de fin y el
  razonamiento en `ModelInvocationResult.Completion`, que usa `ModelRun.FinishReason` y donde `null` significa
  desconocido. `BLOCKED` se traduce a `CONTENT_FILTER`.
- `ModelInvocationResult` suma un solo componente, `completion`. El record ya tenía 11 componentes y no
  tiene Javadoc de tipo, así que no se reordenó, para no tocar sus 200 usos. `withCompletion(...)` y
  `truncated()` evitan repetir el constructor canónico. `withEvaluatorContext` y la normalización del texto
  en `ModelInvocationService` y `FallbackInvocationExecutor` conservan `completion`.
- En el gateway, la validación del `EVALUATOR` en `ModelInvocationService` y `FallbackInvocationExecutor`
  rechaza primero una respuesta `LENGTH` con `TruncatedModelResponseException`, que es un tipo de
  `InvalidModelResponseException`. La rechaza aunque su JSON cierre por casualidad.
- `AttemptEvaluationService.invokeModel` difiere ese caso como `INVALID_MODEL_RESPONSE` con el detalle
  "truncada". Repite el chequeo sobre el resultado, por si llega con `LENGTH` sin pasar por esa validación,
  dentro de la misma llamada, para no agregarle ramas a una clase que ya está en el límite de `GodClass`. El log del
  diferimiento agrega `[respuesta truncada por el tope de salida]` sin incluir el contenido.
- `GatewayPracticalGraderModel` usa el `finishReason` del proveedor cuando lo conoce. Solo si no lo conoce
  sigue con la heurística `outputTokens >= outputCap`. El costo usa `outputTokens`, que ya incluye el
  razonamiento.
- `application.yml` documenta cómo sumar a `LLM_PROVIDERS_GEMINI_ALLOWED_MODELS` el modelo de
  `EVALUATOR`/`PRACTICAL_GRADER`, y advierte que el razonamiento consume `LLM_EVALUATION_MAX_OUTPUT_TOKENS`.

**Precio.** Antes no había tarifa para el proveedor `gemini`: el gateway lo cobraba a 0 y el presupuesto diario
nunca lo frenaba. `llm.gateway.pricing.usd-per-1k-tokens.gemini` pasa a `0.0025`, que es la tarifa de salida de
`gemini-3.5-flash-lite`: USD 2.50/M, razonamiento incluido, según
[la página de precios de Google](https://ai.google.dev/gemini-api/docs/pricing) al 2026-10-24. Como con Groq,
es una cota conservadora: se aplica una sola tarifa a la entrada y a la salida. Se puede pisar con
`LLM_GATEWAY_PRICING_USDPER1KTOKENS_GEMINI`.

## Fuera de alcance

- Leer `completion_tokens_details.reasoning_tokens` de OpenAI y los bloques `thinking` de Anthropic.
- Pedir JSON estructurado a OpenAI (`response_format`) y a Anthropic.
- El camino sin IA y el golden set/calibración, que van en otras ramas del mismo plan.

## Evidencia

- Tests nuevos: `GeminiProviderAdapterFinishReasonTest` (`MAX_TOKENS`, `thoughtsTokenCount`,
  `responseMimeType`), `OpenAiCompatibleFinishReasonTest`, `AnthropicFinishReasonTest`,
  `ProviderReplyFinishReasonTest`, `ModelInvocationResultCompletionTest`, `ModelInvocationServiceTruncationTest`
  y `EvaluatorOutputGuardDiagnosticTest`.
- Casos nuevos en `GatewayPracticalGraderModelTest` (el motivo del proveedor gana a la heurística y se cobra
  el razonamiento), `AttemptEvaluationServiceTest` (respuesta truncada) y `LangChain4jModelAdapterTest`
  (`structuredJson` solo en `EVALUATOR`; propagación del motivo y del razonamiento).
- El gate completo está en el mensaje de entrega de la rama.

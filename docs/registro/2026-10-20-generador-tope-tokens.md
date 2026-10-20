# Generador — tope propio de tokens de salida

Fecha: 2026-10-20. Épica «EP-11 · Generador de preguntas teóricas».
Sin cambios de contratos, base de datos ni dependencias. Agrega la propiedad
`llm.generator.max-output-tokens` (`LLM_GENERATOR_MAX_OUTPUT_TOKENS`), 2048 por defecto.

## Por qué

En una prueba local de punta a punta con un modelo real (`openai/gpt-oss-120b` en Groq, productor
`real`, material de la demo del generador), los dos pedidos terminaron en `FAILED` después de tres
intentos:

- De 7 llamadas al modelo, 5 terminaron en `INVALID_RESPONSE` con **512 tokens de salida exactos** y el
  error «La respuesta del modelo llegó vacía». Las 2 que salieron bien usaron 348 y 268 tokens.
- `gpt-oss` es un modelo que razona antes de responder, y ese razonamiento cuenta como tokens de salida.
  Cuando se come el tope, la pregunta no llega a escribirse.
- El generador usaba el tope fijo de 512 del adaptador (`LangChain4jModelAdapter`), el mismo del tutor.
  El evaluador ya tenía su propio tope (`llm.evaluation.max-output-tokens`, 2048) y el moderador usa
  1024 por el mismo motivo.

Con el proveedor fake el flujo completo funcionó (pedido, borrador, edición, descarte, regeneración,
aprobación y versión nueva); el problema aparece solo con un modelo que razona.

## Qué cambia

| Dónde | Qué |
|---|---|
| `LangChain4jModelAdapter` | `GENERATOR` usa su propio tope de tokens de salida, configurable y validado como positivo, igual que `EVALUATOR`. El tutor y el resto de las funciones siguen en 512 |
| `application.yml` | `llm.generator.max-output-tokens: ${LLM_GENERATOR_MAX_OUTPUT_TOKENS:2048}` |
| `compose.server.yaml` y `.env.example` | La variable nueva junto a la del evaluador, y los comentarios que decían que el generador seguía en 512 |

## Qué no cambia

- El tutor: conserva 512 porque tiene un plazo de 2,5 s. Si se quiere revisar, es un cambio aparte y
  medido.
- Contratos, base de datos y dependencias. En el servidor no hace falta configurar nada: el valor por
  defecto es 2048.
- El generador sigue siendo un trabajo en segundo plano, sin el corte de 3 s del Gateway.

## Límites

- **Un tope más alto reduce el problema, pero no lo garantiza.** El largo del razonamiento cambia en
  cada llamada; 2048 da unas cuatro veces más margen que el uso observado en las respuestas buenas.
  Hay que medirlo con el modelo real después de este cambio. Medición posterior:
  [prueba con modelo real](2026-10-20-generador-prueba-modelo-real.md), con 25 llamadas OK y ninguna
  respuesta vacía.
- **Una pregunta que falla tumba el pedido entero.** Si una sola respuesta llega vacía, se pierden las
  demás y el trabajo reintenta todo. Que esa pregunta quede marcada como `generation_failed` (el campo
  ya existe en el borrador) es una mejora aparte.
- **Esfuerzo de razonamiento.** Pedirle al modelo que razone menos (`reasoning_effort: low`, como hace
  el moderador en su adaptador propio) acortaría el razonamiento, pero `InferenceSettings` no tiene ese
  parámetro y no todos los proveedores lo aceptan. Queda como mejora futura.
- En Groq la plataforma solo ofrece `gpt-oss-120b`, `gpt-oss-20b` y `qwen3.8-27b`
  (`OpenAiModelCatalog`); los tres razonan, así que no hay un modelo sin razonamiento para elegir sin
  cambiar ese catálogo.

## Pruebas

`LangChain4jModelAdapterTest`:

- El generador envía su propio tope configurado.
- El tutor y las demás funciones (por ejemplo `moderator`) siguen en 512; el evaluador conserva el suyo.
- Un tope no positivo del generador o del evaluador se rechaza al construir el adaptador.

`GatewayPhysicalAccountingIT` se actualizó porque construye el adaptador con el nuevo parámetro.

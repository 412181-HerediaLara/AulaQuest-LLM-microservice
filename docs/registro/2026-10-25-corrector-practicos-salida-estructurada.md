# El corrector de prácticos pide la salida estructurada al proveedor

> **Fecha:** 2026-10-25
> **Rama:** `feature/practical-grader-structured-output`
> **Contratos afectados:** ninguno (OpenAPI/AsyncAPI sin cambios; sin migraciones).

## Qué pasaba

Desafíos Prácticos manda inferencias `PRACTICAL_GRADER` con un `output_schema`. El esquema solo se
usaba para validar la respuesta (`SCHEMA_INVALID`); nunca se le mandaba al modelo, que veía
únicamente el prompt. Gemini (`gemini-3.5-flash-lite`, asignado globalmente a la función) devolvía
JSON válido con `STOP` pero fuera del esquema: `evaluations` en lugar de `criteria`, o `label` y
`description` extra en cada criterio. Dos inferencias del 2026-10-25 (07:53 y 08:23 UTC) quedaron
`FAILED`.

## Qué se decidió

Mandar el esquema al proveedor como salida estructurada, sin cambiar la validación posterior.

1. **SPI** (`provider-spi`): record `ResponseFormat(name, jsonSchema)` y método por defecto
   `AiProviderAdapter.invoke(credential, invocation, format)`, que ignora el formato y delega en
   `invoke(credential, invocation)`. Anthropic, fake y onnx quedan como estaban. No se agregaron
   componentes a `ProviderInvocation` ni a `InferenceSettings`.
2. **Gemini**: con formato agrega a `generationConfig` `responseMimeType: application/json` y
   `responseJsonSchema` con el esquema sin la clave `$schema`. Se usa `responseJsonSchema` y no
   `responseSchema`, que es el subconjunto OpenAPI de Google y rechaza `additionalProperties`.
3. **OpenAI-compatible**: con formato agrega
   `response_format: {type: json_schema, json_schema: {name, schema, strict: false}}`. `strict` va en
   `false` porque el modo estricto exige todas las propiedades en `required` y
   `additionalProperties: false`, y el esquema de Desafíos no tiene por qué cumplirlo.
4. **App**: `ProviderInvocationGateway.invoke(deploymentId, credential, invocation, format)` pasa el
   formato por el mismo camino de reintentos, métricas, costo y observaciones.
   `ResolvedModelInvocation` suma `responseSchema` (opcional; se conservan los constructores
   anteriores). `LangChain4jModelAdapter` arma el `ResponseFormat` solo si hay esquema, y
   `GatewayPracticalGraderModel` pasa `payload.outputSchema()`.

Sin esquema nada cambia: el cuerpo que reciben los proveedores es idéntico al anterior, y TUTOR,
EVALUATOR y las demás funciones no mandan formato.

## Qué no se tocó

- `ProviderCapabilities.structuredJson` de Gemini sigue en `false`: se muestra en la UI y entra en
  lo guardado de cada modelo; es otro tema.
- La validación `SCHEMA_INVALID` de `ExecuteInference` no cambia.

## Riesgo aceptado

Un modelo OpenAI-compatible que no soporte `response_format` va a contestar 400 y la inferencia
queda `PROVIDER_ERROR`. Hoy el corrector usa Gemini. `qwen/qwen3.8-27b` por Groq no es alternativa:
Groq rechaza los pedidos de unos 7.500 tokens.

## Corrección posterior (2026-10-25): el formato no llegaba al proveedor

Ya desplegado este cambio (imagen `develop-e16dfba`), la inferencia `d7f61f54` de las 19:35 UTC volvió
a quedar `SCHEMA_INVALID` (`evaluations` en lugar de `criteria`). `ProviderRegistry` envuelve cada
adapter en `EndpointGuardedProviderAdapter`, que no sobrescribía `invoke(credential, invocation, format)`:
regía el método por defecto del SPI, que descarta el formato, y Gemini nunca recibía
`responseJsonSchema`. Los tests anteriores probaban los adapters directo, sin pasar por el registro.

- `EndpointGuardedProviderAdapter` y `LocalDemoOpenAiCompatibleAliasProviderAdapter` reenvían el
  formato; el envoltorio aplica el mismo `guard.check(credential)` antes de conectar.
- Tests: `GeminiRegistryResponseFormatTest` (registro → Gemini, con y sin esquema),
  `EndpointGuardedProviderAdapterResponseFormatTest` (reenvío y rechazo de dirección interna) y
  `LocalDemoAliasResponseFormatTest`.

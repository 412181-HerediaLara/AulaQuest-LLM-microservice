# Inferencia: se acepta un único bloque markdown alrededor del JSON

Fecha: 2026-10-24. Épica «#345 · G03 Evaluador». Rama: `fix/inference-json-code-fence`
(desde `origin/develop` 1f86f9165).
Contrato: `llm-service-v1-inferencias.openapi.yaml` 0.2.0, sin cambios; OpenAPI 4.17.2 (solo texto de
`raw_text`).

## Decisión anterior

`InferenceReplyHandler` validaba la salida del proveedor tal como llegaba. Si el modelo
envolvía un JSON correcto en un bloque markdown, el parser fallaba y la operación terminaba
`FAILED / SCHEMA_INVALID` con `output_schema_errors = [{"path":"","message":"output is not valid JSON"}]`,
aunque el contenido fuera válido.

## Motivo

En producción, el 24/10/2026, la inferencia `daaf8ccf-a4bf-398a-835d-8d8ca09eb131`
(modelo `qwen/qwen3.8-27b` por Groq) devolvió ```` ```json { "verdict": "APPROVED", ... } ``` ````.
Desafíos Prácticos necesita el JSON limpio: si recibe la envoltura también falla en su propio parser.

## Regla vigente

1. Si la salida, sin espacios al principio ni al final, es **exactamente** un bloque
   ```` ```json … ``` ```` o ```` ``` … ``` ```` sin lenguaje, se quita la envoltura antes de
   validar contra el esquema.
2. Si el contenido valida, la operación se completa con el JSON limpio; eso es lo que se
   devuelve a Desafíos Prácticos.
3. Todo lo demás no cambia: prosa antes o después, varios bloques, texto después del JSON
   dentro del bloque, JSON inválido dentro del bloque o JSON que no cumple el esquema siguen
   terminando en `SCHEMA_INVALID`, conservando la salida original y las violaciones por ruta.
   El contenido del bloque se lee estricto (`FAIL_ON_TRAILING_TOKENS`): si sobra algo después
   del JSON, no es JSON válido.
4. Un JSON plano sin envoltura se completa exactamente igual que antes, sin normalizar su texto.

## Contrato

El esquema de `response_format` del contrato 0.2.0 no cambia. Sí cambia el contenido de
`output.raw_text` en un caso: si toda la salida es un único bloque markdown cuyo JSON cumple el
esquema, `raw_text` lleva el JSON sin la envoltura. En cualquier otro caso, incluidos los fallos,
sigue siendo el texto exacto del modelo. La OpenAPI 4.17.2 lo dice en la descripción de
`raw_text`, sin campos nuevos; Desafíos Prácticos lee `raw_text`, no `parsed`.

## Evidencia de prueba

Sobre `8a05a1f39`:

| Comando | Resultado |
|---|---|
| `git diff --check origin/develop...HEAD` | ok |
| `./mvnw clean compile` | BUILD SUCCESS |
| `./mvnw test -pl app -am '-Dtest=InferenceReplyHandler*' -Dsurefire.failIfNoSpecifiedTests=false` | 7/7 ok: bloque `json` válido, bloque sin lenguaje, violación de esquema dentro del bloque, prosa alrededor del bloque, dos bloques, texto después del JSON dentro del bloque y JSON plano |
| Tests de contrato e inferencia (`OpenApi*Test`, `*ContractTest`, `Inference*Test`, …) | 313 ok |
| `./mvnw -pl app checkstyle:check pmd:check` | 0 violaciones |
| `./mvnw verify` | no corrido sobre este commit; en `102185dcc`: BUILD SUCCESS, 1614 tests, cobertura >= 90 % |

## Aviso a Desafíos Prácticos

No bloquea este fix, pero conviene que su prompt pida «solo JSON, sin markdown». Aun así, si el
modelo agrega la envoltura, la salida les llega sin ella.

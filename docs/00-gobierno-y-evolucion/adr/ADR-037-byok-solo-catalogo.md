# ADR-037 — BYOK solo desde su catálogo

Estado: propuesto.
Fecha: 2026-11-23.
Relacionados: ADR-036 (catálogo BYOK sin credencial), ADR-034 (BYOK del alumno en el asistente), ADR-035
(integración con Codex y modelos habilitados).
Reemplaza: la regla de coexistencia de ADR-036, por la que el catálogo se sumaba a los modelos de las credenciales de
la organización.

## Contexto

ADR-036 agregó el catálogo BYOK pero lo sumó a la fuente anterior. Toda consulta BYOK seguía aceptando también los
modelos de las credenciales de la organización, así que la pantalla de keys de alumnos mostraba un mismo modelo una
vez por credencial (22 filas para Groq, 11 de ellas `openai/gpt-oss-120b`), la habilitación se guardaba por
despliegue (varias para el mismo modelo) y un curso podía quedar atado a la credencial de una persona.

## Decisiones

- **D1 — Fuente única.** Un modelo es BYOK si y solo si es de un proveedor del catálogo (de la organización, o de un
  curso solo en ese curso) o es el Codex del catálogo. Ninguna consulta BYOK (listado del admin, marcas, política del
  curso, cadena del alumno, proveedores admitidos) lee `provider_credentials` para resolver un modelo. Un
  `deployment_id` que no cumple esto es 422 en `PUT /admin/byok-models` y en `PUT .../student-key-policy`.
- **D2 — Gemini y Anthropic nativos.** `known-providers` suma `gemini` y `anthropic`. El adaptador se deriva del id
  del proveedor (`gemini`, `anthropic`; el resto `openai-compatible`) sin columna nueva y se guarda como
  `provider_key` del despliegue. Solo se crean eligiendo el conocido; una URL propia es siempre compatible con OpenAI
  y un host reservado sigue siendo 422. Un proveedor de catálogo queda admitido para la key del alumno (extiende C1
  de ADR-036); el turno sale por el adaptador nativo y el host fijo.
- **D3 — Migración V333.** Relaja `model_deployments_byok_catalog_chk` a los tres adaptadores y lleva al catálogo,
  una sola vez por (organización, alcance, proveedor, modelo), lo que ya estaba marcado o fijado, fusionando marcas y
  repuntando fijados. No toca credenciales ni su historial.
- **D4 — Una entrada por modelo.** Un `model_id` aparece una vez por proveedor y alcance: uno por (organización,
  proveedor) y uno por (curso, proveedor), sin repetir el que la organización ya tiene. El alta repetida es 409
  `CONFLICT` con el lugar donde ya está cargado.
- **D5 — Contrato.** OpenAPI 4.132.0 → 4.133.0, aditivo.
- **Sin cambios.** `admitted-providers` (sigue limitando lo que ya limitaba), credenciales de la organización,
  Codex device login, `/model-assignments`, `/function-policies` y el Cuaderno.

## Consecuencias

- Cada modelo BYOK tiene una sola habilitación y una sola fila; quien quiera Groq con un modelo lo carga en el
  proveedor Groq del catálogo.
- Los modelos de credenciales dejan de ser BYOK; los grupos que la migración no puede mudar (id de proveedor de más de
  32 caracteres o URL ilegible) pierden su marca y quedan en un `NOTICE`.
- Gemini y Anthropic del catálogo solo se prueban con un stub; la primera llamada real la valida una persona.

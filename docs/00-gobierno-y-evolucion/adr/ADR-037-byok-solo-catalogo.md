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
- **D3 — Migración V334.** Relaja `model_deployments_byok_catalog_chk` a los tres adaptadores y lleva al catálogo,
  una sola vez por (organización, alcance, proveedor, modelo), lo que ya estaba marcado o fijado, fusionando marcas y
  repuntando fijados. Un modelo que la organización ya tiene en ese proveedor (por una credencial GLOBAL o en su
  catálogo) no se copia a un curso: el de la credencial del curso va a la organización, y las copias de curso que ya
  había en el catálogo quedan `DISABLED` con sus fijados en el de la organización. Un proveedor que alguien sacó del
  catálogo (solo hay filas con `removed_at`) no se vuelve a crear. Lo que no se muda queda en
  `llm.byok_catalog_only_skipped`. Las posiciones de los fijados se renumeran 0..n-1 por curso, como las escribe la
  política. No toca credenciales ni su historial.
- **D3.1 — Excepción `KEPT_IN_COURSE`.** El paso al modelo de la organización solo se hace si el curso conserva el
  acceso: el de la organización es elegible para el Agente de código tal como lo evalúa la cadena del alumno
  (habilitado y con retención `FORCED_NO_STORE`/`NOT_VISIBLE_TO_OWNER` o aceptada por el ADMIN), o el del curso no lo
  era. Si no, el modelo del curso queda en el curso con su marca y su fijado, y se registra como `KEPT_IN_COURSE`. La
  aceptación del docente nunca se copia a la organización: lo habilitaría en todos los cursos. Ante una retención sin
  declarar, la migración es conservadora: no cuenta al de la organización como elegible y sí al del curso. Es la única
  situación en la que D4 admite el mismo modelo en la organización y en un curso, y es transitoria.
  **Cómo se resuelve:** el ADMIN decide si habilita el modelo de la organización (Keys de alumnos, aceptando la
  retención si hace falta). Si lo habilita, el curso ve las dos entradas: el guardado de marcas del ADMIN no toca las
  de los modelos de curso. Entonces el docente (o el ADMIN desde el curso) fija el de la organización en la política
  del curso y después quita la copia del catálogo del curso (`DELETE /courses/{courseId}/student-key-catalog/models/
  {deploymentId}`, «Quitar del catálogo» en el detalle del modelo), que la saca también de la política. En ese orden
  el curso no se queda sin modelo en ningún momento. Si el ADMIN decide no habilitarlo, la copia del curso sigue
  sirviendo como antes. Los casos pendientes se listan con la consulta de `docs/registro/2026-11-23-byok-solo-catalogo.md`.
- **D4 — Una entrada por modelo.** Un `model_id` aparece una vez por proveedor y alcance: uno por (organización,
  proveedor) y uno por (curso, proveedor), sin repetir el que la organización ya tiene. El proveedor se compara por su
  id público, no por su fila: un "groq" del curso y uno de la organización son el mismo proveedor. El alta repetida es
  409 `CONFLICT` con `params.scope` (`ORGANIZATION` o `COURSE`). La organización manda sobre el curso, como en el alta
  de proveedores: si el ADMIN carga un modelo que algún curso ya tenía, los fijados de esos cursos pasan al de la
  organización y la copia del curso sale del catálogo.
- **D5 — Contrato.** OpenAPI 4.133.0 → 4.134.0. Aditivo en el esquema, pero cambia el comportamiento (los `GET` dejan
  de devolver modelos de credenciales y los `PUT` los rechazan): se despliega junto con el front
  (2026-P4-FE/2026-PIV-TPI-FE#3171).
- **Sin cambios.** `admitted-providers` (sigue limitando lo que ya limitaba), credenciales de la organización,
  Codex device login, `/model-assignments`, `/function-policies` y el Cuaderno.

## Consecuencias

- Cada modelo BYOK tiene una sola habilitación y una sola fila; quien quiera Groq con un modelo lo carga en el
  proveedor Groq del catálogo.
- Los modelos de credenciales dejan de ser BYOK; los grupos que la migración no puede mudar (id de proveedor de más de
  32 caracteres, URL ilegible o proveedor dado de baja) pierden su marca y sus fijados. Quedan en
  `llm.byok_catalog_only_skipped` (y en un `NOTICE`) con el curso que los tenía fijados, para revisarlos después del
  deploy (consulta en `docs/registro/2026-11-23-byok-solo-catalogo.md`).
- Un curso con `KEPT_IN_COURSE` puede ver el mismo modelo dos veces una vez que el ADMIN habilita el de la
  organización, hasta que el docente fija el de la organización y quita su copia (D3.1).
- Gemini y Anthropic del catálogo solo se prueban con un stub; la primera llamada real la valida una persona.

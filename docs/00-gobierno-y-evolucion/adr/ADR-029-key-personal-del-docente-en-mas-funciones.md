# ADR-029 — La key personal del docente en más funciones de IA

- **Estado:** Aceptado (2026-10-24). Plan `personal-key-mas-funciones` (decisiones D1 a D7, supuestos S2 a S5).
- **Fecha:** 2026-10-24.
- **Origen:** rama `feature/personal-key-mas-funciones`, sobre la PR #308 (AI Gateway: agente, generador por curso).
- **Relación con otros ADR:** amplía la decisión del 2026-10-21 de [ADR-027](ADR-027-api-keys-en-vault-y-configuracion-por-curso.md)
  ("Mis keys"). No toca la calibración institucional.
- **Migraciones:** V187 (usos nuevos) y V188 (corte temporal). Sin dependencias nuevas.
- **Contrato:** OpenAPI 4.25.0 (aditivo).
- **Numeración:** ID local de la carpeta `adr/`; se toma 029 por continuidad con ADR-027 y ADR-028.

## Contexto

Hasta ahora la key personal de un docente servía solo para el Tutor (por curso) y para el generador de
teóricos (por docente). La cátedra quiere que sirva también para el clasificador del tutor, el @agente, el
generador y el corrector de prácticos, el corrector de abiertas y los evaluadores, sin tocar la calibración
de modelos ni abrir un camino por el que una key personal llegue a ser el evaluador de la plataforma.

## Decisión

1. **Un uso por (dominio, función).** `PersonalKeyUse.of(dominio, función)`: el clasificador comparte el dominio
   `TUTOR` con el tutor pero tiene su propio uso (`moderator`). Usos: `generator` (uno por docente) y `tutor`,
   `moderator`, `authoring`, `practical_grader`, `open_answer_grader`, `agent`, `evaluator` (uno por curso; la
   última activación reemplaza a la anterior; la activa cualquier docente con escritura en el curso).
2. **El @agente tiene su propia key (D7).** El enrutamiento va por el dominio de la llamada: funciona aunque el
   agente herede la configuración del tutor y la llamada salga con la función `TUTOR`. Un docente con key solo en
   el tutor no la tiene en el agente. La recuperación (RAG) y los embeddings siguen con la plataforma: la key
   personal solo responde chat.
3. **Solo modelos recomendados (S2).** Se activa el modelo recomendado para la función (`RecommendedModels`); donde
   no hay recomendado (prácticos, abiertas, agente), cualquier modelo de chat. Cambia lo que un docente podía
   elegir en el tutor y el generador de teóricos (hoy solo `openai/gpt-oss-120b`) y en el clasificador
   (`openai/gpt-oss-20b`). Se rechaza con `LLM_DEPLOYMENT_KIND_MISMATCH` y `params.recommended`.
4. **Intento con la key y caída al sistema.** Cada función prueba primero la key activada y, si la llamada
   **no generó** (falla del proveedor o respuesta inválida), sigue con su configuración de siempre
   (`PersonalKeyAttempt`). Un timeout del camino personal no se reintenta con la key de la plataforma: el
   proveedor pudo haber generado y cobrado, así que se devuelve resultado incierto, igual que en el camino
   sin key personal. En el corrector de abiertas, un timeout con la key del docente deja la corrección
   sin IA (`UNAVAILABLE`) en vez de repetir con la plataforma. El generador de teóricos conserva su regla:
   error explicado, sin caer a la plataforma.
5. **Costo y topes.** Toda llamada con una key con dueño corre sin costo para la plataforma (`PersonalKeyCall`). El
   tope por alumno es el mismo del tutor y cuenta lo que gastó con keys personales en lo que ve **y se identifica
   por alumno**: tutor (con el clasificador), @agente y evaluador. Los correctores (`practical_grader`,
   `open_answer_grader`) no llevan `student_id` en su contrato, así que no se topean; tampoco aplica al generador
   de prácticos (S5).
6. **Corte automático (D5).** Tres fallas seguidas cortan la key 10 minutos, duplicando hasta 60; un éxito o el
   "Probar" del docente reinician la cuenta. El saldo agotado se reabre al rotar la key (otra revisión) o con
   "Probar". La cuenta vive en `credential_economic_availability` (compartida entre réplicas). Las keys personales
   se cuidan siempre; el interruptor `llm.gateway.economy.credential-availability-enabled` sigue gobernando solo a
   las de la plataforma. N, minutos y máximo: `llm.gateway.personal-keys.*`. El estado se informa como `SUSPENDED`
   con motivo y fechas en `GET /courses/{courseId}/personal-keys`. Un breaker aparte por key (la clave del breaker
   incluye la credencial y su revisión): la falla de una key personal no abre el de la plataforma.
7. **Consumo propio.** `GET /me/ai-consumption/credentials`: cada docente ve solo el gasto de sus keys.
8. **Blindaje de la calibración.** La calibración institucional corre bajo `PLATFORM` y `admits()` rechaza ese
   dominio para keys personales. Además se rechaza una key con dueño al crear un candidato, al marcarla verificada
   por calibración y al promoverla (`CalibratedEvaluatorPromotion.promote` reasigna el evaluador de toda la
   plataforma). La calibración en sí no cambia.
9. **Evaluadores con el mismo modelo (D1, D2).** Los evaluadores (tutor y abiertas) usan la key del docente solo si
   el modelo es **el mismo** que ya calibró la administración para el curso: igualdad de `providerKey`, host de
   destino, `modelId` y `modelVersion`. La igualdad se revalida al resolver y otra vez en el guardarraíl del
   despacho (`PersonalKeyRouting.admits`): una recalibración entre esos dos momentos no deja la key del docente
   sobre un modelo que ya no es el evaluador activo. Para `evaluator` el 422 devuelve el modelo activo en
   `params.recommended` (no la lista de recomendados de la función). **Excepción acotada (D1):** el backend prohíbe
   a propósito el fallback del evaluador (`EVALUATOR_FALLBACK_FORBIDDEN`); si la key del docente falla, el
   evaluador cae al **mismo modelo con la credencial de la plataforma**, nunca a otro modelo ni a otro proveedor, y
   antes de la corrección diferida. No se generaliza a otras funciones. **Alcance de la corrección de abiertas:**
   usa la key `open_answer_grader`; la key `evaluator` solo entra si el curso **no** tiene un modelo propio de
   `open_answer_grader` (en ese caso el corrector usa el modelo del evaluador y prueba su key después). Si el curso
   sí tiene modelo propio del corrector, la key `evaluator` no se usa para abiertas.

## Fuera de alcance

Chat del material y RAG, embeddings, moderación social, asistente del evaluador (borrador de prompt y casos de
referencia, D6) y la calibración de modelos nuevos de key personal.

## Consecuencias

- Sin interruptores por función (S3): apagar una función exige un despliegue o un revert.
- El aviso al suspender es solo el estado en el drawer de la card (S4).
- La cuenta de fallas escribe la fila de disponibilidad en cada llamada personal exitosa
  (`recordSuccess`) y en cada falla. Se acepta como costo conocido; antes de optimizarlo se mide el
  p95 del Gateway con una key personal y, si aparece, se cachea por credencial y revisión (D-C).
- La PR #308 ya está en `develop`: la rama se actualizó con `origin/develop` mediante **merge, sin rebase**, y las
  migraciones quedaron en **V187 y V188** porque V186 ya estaba tomada por la ruta y revisión del repositorio RAG.
  Commits intermedios de esta rama las numeraron V185/V186: una base que haya aplicado esa numeración necesita
  `flyway repair` (o recrearse) antes de actualizar, porque el checksum de V185/V186 ya no coincide.

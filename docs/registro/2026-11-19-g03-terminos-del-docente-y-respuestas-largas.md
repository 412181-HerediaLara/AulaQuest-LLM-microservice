# G03 — Corrector sin IA: respuestas modelo largas y términos del docente

Fecha del registro: 2026-11-19. Épica G03 "Corrector de preguntas abiertas teóricas". Sigue a las
[familias de palabras](2026-11-16-g03-lexico-familias-de-palabras.md).

> **Propuesto el 2026-11-19, pendiente de la revisión del PR.** El camino sin IA ya no topa en 15 los términos de
> la respuesta modelo y, con más de 15, baja la aceptación según el largo. El pedido de corrección acepta los
> términos que deja el docente al corregir (`key_terms`, con sinónimos). `corrector_version` pasa de
> `open-answer-no-ai-v6` a `open-answer-no-ai-v7`, y suma `-teacher` cuando corrige con los términos del docente. OpenAPI 4.110.0 (aditivo). Sin migración.

## Decisión anterior

- La respuesta modelo aportaba como máximo 15 términos, los más repetidos y, a igual cantidad, los primeros. En
  una respuesta modelo larga quedaban afuera las palabras del final, aunque fueran las clave ("mutaciones",
  "POST", "PUT", "DELETE", "HttpClient" en la pregunta de `httpResource()`).
- La aceptación era siempre del 70 %: en una respuesta modelo larga, una respuesta correcta y más corta casi
  nunca llegaba.
- Sin respuesta modelo, el material se buscaba en todos los documentos activos del curso. En las pruebas del
  18/11, la pregunta de `Counter`, `UpDownCounter` y `Gauge` tomó la transcripción de un video de Python y una
  respuesta completa sacó 0.
- El docente no podía corregir los términos: lo automático siempre adivina qué palabra importa.

## Qué se decidió

1. **Sin tope en la respuesta modelo** (`llm.open-answer.key-terms.unlimited-reference-terms`, `true` por
   defecto): aporta todos sus términos.
2. **Aceptación según el largo** (`llm.open-answer.coverage.length-adjusted`, `true`; `long-reference-terms`,
   15; `min-length-factor`, 0,6): con más de 15 términos que cuentan, la aceptación baja en proporción
   (15 / términos), hasta 0,6 de ella y siempre al menos 0,05 por encima del rechazo. **El rechazo no cambia**:
   bajarlo también subía respuestas negadas a parciales (examen del acervo léxico 30 → 28). Solo con respuesta
   modelo.
3. **Términos del docente** (`key_terms`): reemplazan a los automáticos, con o sin material. Cada término se
   lleva a su raíz como las respuestas; uno de varias palabras cuenta cuando están todas y un sinónimo cuenta
   como el término. Se usan los umbrales de la pregunta tal cual (los eligió el docente). Un término de palabras
   vacías no cuenta; si ninguno cuenta, vuelven los automáticos. El docente los ve como los escribió.
4. **Versión**: v7 es v6 sin tope y con la aceptación según el largo; otra combinación suma `-unlimited` o
   `-length`; con los términos del docente suma `-teacher`.

Quedan para después, como dice el diagnóstico: que el docente elija los contenidos donde buscar el material,
traer solo los fragmentos que se parecen a la pregunta, contar palabras distintas del enunciado en vez de
repeticiones y mostrar el fragmento usado.

## Evidencia

**Acervo léxico** (`LexicalCorpusReportTest`, `lexical/baseline.json` actualizado):

| Set | Escenario | Antes | Ahora | Incorrectas como correctas |
|---|---|---|---|---|
| Práctica | Con respuesta modelo | 58 / 120 | 62 / 120 | 0 → 0 |
| Práctica | Solo material | 38 / 120 | 38 / 120 | 0 → 0 |
| Examen | Con respuesta modelo | 30 / 60 | 30 / 60 | 0 → 0 |
| Examen | Solo material | 24 / 60 | 24 / 60 | 0 → 0 |

**Acervo de respuestas largas** (nuevo, `lexical/long/`, `LongAnswerCorpusReportTest`): 10 preguntas, cuatro de
las pruebas del 18/11, 70 casos.

| Variante | Acuerdo | Incorrectas como correctas | Correctas como incorrectas |
|---|---|---|---|
| Antes: tope de 15, umbral fijo (v6) | 41 / 70 | 0 | 5 |
| Sin tope, umbral fijo | 40 / 70 | 0 | 7 |
| Sin tope, aceptación según el largo (v7) | 45 / 70 | 0 | 7 |
| Términos del docente | 58 / 70 | 1 (`lg-034`) | 0 |

- Con más términos, dos respuestas correctas cortas (`lg-023`, `lg-045`) quedan debajo del rechazo; con los
  términos del docente salen correctas.
- `lg-034` usa los términos del índice con las relaciones al revés ("acelera las inserciones"): con los términos
  del docente sale correcta. Es el límite de un corrector por palabras; el docente revisa siempre.
- La negación tiene un alcance largo: "no sirve para mutaciones (POST, PUT, DELETE), que siguen con HttpClient"
  niega también `HttpClient` en la respuesta modelo, y una respuesta que lo afirma no lo cubre (`lg-023`). Queda
  como hallazgo para el registro de la negación.

Se eligió 15 y 0,6 con la práctica y las respuestas largas; el examen solo mide. Entre 0,5 y 0,65 el resultado es
el mismo; con 12 o 10 términos de largo, el examen aprobó incorrectas (`le-018`, `le-028`).

## Archivos

- Dominio: `CoverageTolerance.forTermCount`, `KeyTerms.ofTeacher`, `TeacherKeyTerm`, `CoverageRules.alternatives`,
  `CoverageCorrector` (términos de varias palabras y sinónimos), `KeyTermsRules.unlimitedReferenceTerms`.
- Servicio: `OpenAnswerCorrectionService`, `CorrectionCommandValidator`, `ReferenceMaterialService`,
  `OpenAnswerKeyTermsProperties`, `OpenAnswerCoverageProperties`.
- Búsqueda: `OpenAnswerMaterialSearchPort`, `RagStatementMaterialSearch`, `RagActiveDocumentQueryPort`.
- Contrato: `docs/contracts/llm-service.openapi.yaml` 4.110.0; `application.yml`.

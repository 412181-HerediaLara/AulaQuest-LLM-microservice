# G03 — Términos clave del corrector sin IA: sin dilución y sin el enunciado

Fecha del registro: 2026-11-06. Épica G03 "Corrector de preguntas abiertas teóricas". Paso 1 del plan para
mejorar el léxico, medido con el [acervo léxico](2026-11-06-g03-acervo-medicion-lexico.md).

> **Decidido el 2026-11-06 por el responsable de LLM (Tema 07).** Cambia el resultado del camino sin IA, no el
> contrato: los campos son los mismos y `corrector_version` (texto libre) pasa a `open-answer-no-ai-v2`. Se vuelve
> a las reglas anteriores por configuración, sin recompilar.

## Decisión anterior

`KeyTerms` armaba los términos así:
- hasta 15 de la respuesta modelo;
- **más** hasta 10 del material, aunque hubiera respuesta modelo;
- con las palabras del enunciado que aparecen en el material primero.

## Motivo

El acervo léxico mostró dos problemas:
- **Dilución.** Con respuesta modelo, los términos del material bajaban la cobertura: una respuesta con todos
  los conceptos salía "parcial". Solo 2 de 12 respuestas completas de práctica salían correctas.
- **Enunciado.** Repetir la pregunta sumaba cobertura, y una respuesta que solo repite el enunciado podía salir
  parcial en vez de incorrecta.

## Qué se decidió

1. **Con respuesta modelo, el material no suma términos**
   (`llm.open-answer.key-terms.material-terms-with-reference`, por defecto 0). Sin respuesta modelo, el material
   sigue aportando hasta `max-fragment-terms`.
2. **Las palabras del enunciado no cuentan** (`llm.open-answer.key-terms.exclude-statement-terms`, por defecto
   `true`), ni de la respuesta modelo ni del material. Si eso deja la pregunta sin términos, se usan igual.
3. `corrector_version` pasa a `open-answer-no-ai-v2`. Con `10` y `false` se vuelve a las reglas anteriores y a
   `open-answer-no-ai-v1`.

Las reglas se eligieron con el set de **práctica**; el de examen solo midió.

| Variante (práctica, 120 casos) | Con respuesta modelo | Solo material |
|---|---|---|
| Antes | 29 aciertos, 0 incorrectas como correctas | 25, 1 |
| Material 3 con respuesta modelo, sin enunciado | 38, 0 | 37, 0 |
| **Material 0 con respuesta modelo, sin enunciado (elegida)** | **41, 0** | **37, 0** |
| Elegida + solo palabras de la respuesta modelo que están en el material | 54, **7** | 37, 0 |
| Elegida, pero el enunciado cuenta sin respuesta modelo | 41, 0 | 25, 1 |

La variante de 54 aciertos **aprueba 7 respuestas negadas**: queda para cuando haya detección de negación
(paso 5).

## Resultado (línea de base nueva)

| Set | Escenario | Antes | Ahora | Incorrectas como correctas | Correctas como incorrectas |
|---|---|---|---|---|---|
| Práctica | Con respuesta modelo | 24 % | **34 %** | 0 → 0 | 19 → 14 |
| Práctica | Solo material | 21 % | **31 %** | 1 → 0 | 20 → 24 |
| Examen | Con respuesta modelo | 22 % | **37 %** | 0 → 0 | 11 → 10 |
| Examen | Solo material | 27 % | **32 %** | 1 → 0 | 11 → 17 |

**Costo aceptado:** sin respuesta modelo, más respuestas correctas quedan como incorrectas, porque pierden la
palabra principal del tema (que está en el enunciado). La sugerencia sin IA nunca se asienta sola y el profesor
siempre la revisa; a cambio, ninguna incorrecta sale correcta y repetir la pregunta deja de sumar.

## Regla vigente

- Con respuesta modelo, los términos clave son solo los suyos, sin las palabras del enunciado.
- Sin respuesta modelo, son los del material, sin las palabras del enunciado.
- No cambian el tutor ni la búsqueda del material: `AnswerTerms` y `LexicalSearchPort` no se tocaron.

## Código

- `KeyTermsRules` (dominio) y `KeyTerms.of(..., KeyTermsRules)`; las firmas anteriores dan el mismo resultado que
  antes.
- `OpenAnswerKeyTermsProperties` (`llm.open-answer.key-terms.*`), leída como `statement-terms-first`: opcional,
  y sin valores valen las reglas nuevas.
- `OpenAnswerCorrectionService` arma las reglas y la versión del corrector.
- El acervo usa las mismas reglas, y un test controla que coincidan con `application.yml`.

## Evidencia de prueba

- `KeyTermsRulesTest`, `OpenAnswerKeyTermsPropertiesTest` y dos casos nuevos en
  `OpenAnswerCorrectionServiceTest` (la dilución resuelta y la vuelta a las reglas anteriores).
- Expectativas actualizadas a propósito: `corrector_version` en `OpenAnswerCorrectionControllerTest`,
  `OpenAnswerCorrectionAiIT` y `OpenAnswerCorrectionFallbackIT`; términos sin el enunciado en el controlador y
  en `OpenAnswerCorrectionIT` (sigue saliendo correcta; ahora falta "básicas", que ocupa el lugar de "pila").
- `LexicalCorpusReportTest` con la línea de base nueva.

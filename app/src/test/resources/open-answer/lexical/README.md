# Acervo léxico del corrector sin IA

Mide el **camino sin IA** del corrector de preguntas abiertas: la cobertura de términos de `KeyTerms` y
`CoverageCorrector`. Sirve para saber si un cambio en el léxico lo mejora o lo empeora. El set de la carpeta
de arriba mide el camino con IA. Detalle y motivo en
[`docs/registro/2026-11-06-g03-acervo-medicion-lexico.md`](../../../../../../docs/registro/2026-11-06-g03-acervo-medicion-lexico.md).

**Todo es sintético**, escrito por el equipo. Ningún texto sale de alumnos reales. No reemplaza una medición con
respuestas reales: sirve para **comparar** versiones del léxico, no para afirmar cuánto acierta con alumnos.

| Archivo | Contenido |
|---|---|
| `questions.json` | 6 temas en español, inglés y portugués (18 preguntas): enunciado, material y respuesta modelo |
| `practice-set.jsonl` | 120 casos de 4 temas. **Práctica:** lo único que se mira para ajustar el léxico |
| `exam-set.jsonl` | 60 casos de los otros 2 temas. **Examen:** solo mide |
| `baseline.json` | Lo que logra hoy el léxico en cada set y escenario |
| `long/` | Respuestas modelo largas y términos del docente (registro 2026-11-19): ver su README |

## Reglas

1. **Cada tema está en los tres idiomas y en un solo set.** Lo que se ajusta con la práctica no conoce los temas
   del examen.
2. **Diez respuestas por pregunta**, una de cada tipo:

   | Tipo | Qué prueba | Esperado |
   |---|---|---|
   | `correct_complete` | Las mismas palabras de la respuesta modelo | `correct` |
   | `correct_inflected` | Otras formas de las mismas palabras (plural, verbo, sustantivo) | `correct` |
   | `correct_paraphrase` | Otras palabras, mismo concepto: el límite del léxico | `correct` |
   | `correct_short` | Breve y precisa | `correct` |
   | `correct_typos` | Con errores de tipeo | `correct` |
   | `partial` | Una parte de lo esperado | `partial` |
   | `incorrect_negated` | Los términos clave, negados | `incorrect` |
   | `incorrect_with_terms` | Los términos clave para afirmar algo falso | `incorrect` |
   | `repeats_statement` | Repite el enunciado sin responder | `incorrect` |
   | `off_topic` | Responde otra cosa | `incorrect` |

3. **Cada caso se mide dos veces:** con la respuesta modelo (`with_reference`) y solo con el material
   (`material_only`), los dos escenarios de producción.
4. **El material va escrito en la pregunta.** Simula el fragmento del generador o una búsqueda que encontró lo
   correcto: este acervo **no** mide la búsqueda del material en el RAG.
5. **Un caso del examen no se cambia** una vez commiteado: se crea `exam-set-v2.jsonl`.

## Cómo se mide

`LexicalCorpusReport` arma los términos **igual que producción**: las mismas `KeyTermsRules` que
`OpenAnswerCorrectionService` y los mismos umbrales. `LexicalCorpusReportTest` controla que los valores por
defecto de `llm.open-answer.*` en `application.yml` coincidan con los del informe: si el corrector cambia cómo
arma los términos, el informe tiene que cambiar igual.

| Métrica | Qué es |
|---|---|
| Acuerdo | Casos con el nivel esperado (`correct`, `partial` o `incorrect`) |
| Incorrectas como correctas | El error más grave: una respuesta mala sugerida como buena |
| Correctas como incorrectas | Una respuesta buena sugerida como mala |
| Sin material | `NO_SUPPORT`: no hubo términos contra qué comparar |

## Qué controla CI

| Test | Qué hace |
|---|---|
| `LexicalCorpusSeedFilesTest` | Formato, tamaño, los tres idiomas por tema, un caso de cada tipo y el nivel esperado de cada tipo |
| `LexicalCorpusReportTest` | Escribe `app/target/open-answer-lexical-report.md` y **falla si el léxico empeora** respecto de `baseline.json`: menos acuerdo o más incorrectas como correctas, en cualquier set y escenario |

## Cómo actualizar la línea de base

Solo cuando un cambio **mejora** el léxico o cuando cambia el set:

1. Correr el test, que también escribe `app/target/open-answer-lexical-baseline.json` con los números de hoy:

   ```powershell
   ./mvnw -pl app -am test "-Dtest=LexicalCorpus*Test" "-Dsurefire.failIfNoSpecifiedTests=false" "-Djacoco.skip=true"
   ```

2. Copiarlo sobre `lexical/baseline.json` **en el mismo PR** del cambio.
3. En el PR, mostrar la tabla del informe de antes y de después.

# G03 — Negación y peso de los términos en el corrector sin IA

Fecha del registro: 2026-11-08. Épica G03 "Corrector de preguntas abiertas teóricas". Paso 5 del plan para
mejorar el léxico, medido con el [acervo léxico](2026-11-06-g03-acervo-medicion-lexico.md). Sigue al
[paso 3](2026-11-07-g03-lexico-stemmer.md). El paso 4 (términos de varias palabras) no mejoró y no se mergeó.

> **Decidido el 2026-11-08 por el responsable de LLM (Tema 07).** La **negación** queda **encendida por defecto**
> y `corrector_version` pasa a `open-answer-no-ai-v4`. El **peso por rareza** queda implementado y **apagado**:
> bajó el acuerdo en el examen. No cambia el contrato: `ReviewReason` no suma valores y `corrector_version` ya era
> un texto libre.
>
> **Ajustado el mismo día tras la revisión del PR #447.** La negación llega hasta el fin de la cláusula (ya no a
> 3 palabras), una negación al final niega lo anterior, "falso / incorrecto / lacks" niegan lo que sigue y los
> conectores ("y", "pero", "sino") abren otra cláusula. Ver [Revisión del PR #447](#revisión-del-pr-447).

## Decisión anterior

Cada término clave contaba igual y bastaba con que apareciera en la respuesta, en cualquier sentido.
"Normalizar no elimina la redundancia" cubría `elimina` y `redundancia` como la respuesta correcta. Las negadas
quedaban parciales en lugar de incorrectas (v3: 0 de 12 en práctica, en los dos escenarios).

## Motivo

El error más grave del léxico es sugerir correcta una incorrecta. Las `incorrect_negated` y las
`incorrect_with_terms` usan los mismos términos que la respuesta modelo, y solo la negación o la semántica las
separan. El paso 4 lo confirmó: las incorrectas usan las frases enteras.

## Qué se decidió

1. **Negación** (`Negation`, en `domain`). Un término está negado si lo sigue a una negación dentro de la misma
   cláusula: `.`, `;`, `:`, `!`, `?` y los conectores la cortan (ver la revisión más abajo; la primera versión
   miraba solo de 1 a 3 palabras). Se lee `AnswerTerms.words`, con las palabras vacías, porque "no", "sin" y "ni"
   lo son en español; `AnswerTerms` no cambió.
   - Español: `no`, `nunca`, `jamas`, `ni`, `sin`, `tampoco`.
   - Inglés: `not`, `no`, `never`, `without`, `cannot`, y las contracciones, que quedan partidas: una `t` suelta
     tras una palabra que termina en `n` (`isn't`, `doesn't`, `don't`, `can't`, `won't`).
   - Portugués: `nao`, `nunca`, `sem`, `nem`, `jamais`.
   - No niegan: "no solo / solamente / únicamente", "sin embargo", "not only / just / merely", "não só / apenas /
     somente".
2. **Un término cuenta solo con la polaridad de la referencia.** Si la respuesta modelo lo afirma, el término
   negado en la respuesta queda en `missing_terms`. Si la respuesta modelo lo niega ("el servidor **no guarda** el
   estado"), cuenta solo negado. Sin respuesta modelo, la referencia es el material. Se midió también la regla
   simple ("negado = no cubierto", N1): castiga a las respuestas correctas de las preguntas cuya respuesta modelo
   niega, y empata con v3.
3. **No se agrega un motivo nuevo a `ReviewReason`**: sería un cambio de contrato con Teóricos. El término negado
   simplemente no cubre, y la cobertura decide como antes.
4. **Peso por rareza** (`TermWeights`), la opción más simple del plan: frecuencia inversa entre las oraciones de la
   respuesta modelo y el material, `ln(1 + oraciones / oraciones con el término)`. La cobertura pasa a ser
   `suma(pesos encontrados) / suma(pesos)`. **Solo con respuesta modelo**: sin ella, los términos clave son los más
   repetidos del material y la frecuencia inversa les da justo el peso más bajo (en práctica solo material, las
   correctas sugeridas como incorrectas pasaban de 18 a 33). Queda **apagado**.
5. **Los umbrales 0,7 / 0,3 no cambian.** Bajar el de aceptación a 0,6 suma mucho en práctica (47 → 59), pero casi
   todo viene del umbral y no de este paso: queda como dato para otro paso, medido aparte.
6. **La variante de 54 aciertos del paso 1 no se recupera.** Tomar solo las palabras de la respuesta modelo que
   están en el material sigue aprobando incorrectas aun con la negación (8 en práctica con respuesta modelo): son
   `incorrect_with_terms` y negaciones lejos del término ("does not say a class has a single responsibility").
7. Interruptores: `llm.open-answer.coverage.negation` (`LLM_OPEN_ANSWER_NEGATION`, `true`) y
   `llm.open-answer.coverage.term-weights` (`LLM_OPEN_ANSWER_TERM_WEIGHTS`, `false`).
8. `corrector_version`: `open-answer-no-ai-v4` con la detección de idioma y la negación (los valores por defecto).
   Otra combinación suma `-neg` y `-weighted` a su versión (por ejemplo `open-answer-no-ai-v2-neg`).

## Revisión del PR #447

El revisor mostró que la ventana de 3 palabras hacia adelante aprobaba respuestas que contradicen a la respuesta
modelo. Con la referencia "La sesión se guarda en el servidor" y aceptación en 0,6, salían correctas:

- "La sesión no se guarda en el servidor": `servidor` queda a 4 palabras del "no".
- "La sesión se guarda en el servidor jamás": la negación al final no niega nada.
- "Es falso que la sesión se guarda en el servidor": "falso" no estaba en la lista.

Cambios, medidos solo en práctica:

1. **Hasta el fin de la cláusula.** Todo lo que sigue a la negación queda negado hasta el próximo corte.
2. **Una negación que cierra la cláusula niega lo anterior** ("se guarda jamás"), salvo que sea una opción: "o no",
   "or not", "ou não".
3. **"Falso", "incorrecto" y "lacks"** (y sus formas en cada idioma, con los plurales) niegan lo que sigue y siguen
   contando como término. Si van al final ("ese enfoque es incorrecto") no niegan nada. Los plurales se sumaron en
   la segunda revisión: sin ellos, "falso positivo" negaba `positiv` y "falsos positivos" no, y el término no se
   cruzaba. En el acervo no cambia nada.
4. **Los conectores abren otra cláusula.** Español: `y`, `e`, `pero`, `sino`, `mientras`. Inglés: `and`, `but`,
   `whereas`, `however`. Portugués: `e`, `mas`, `porém`. En "no guarda estado y usa un token", `token` queda
   afirmado.

Se descartaron "evita", "impide", "excepto", "en lugar de" e "instead of" como negadores. En práctica, sumados al
fin de cláusula, bajaban el acuerdo con respuesta modelo de 54 a 51 y subían las correctas sugeridas como
incorrectas de 22 a 26 con solo material.

### Práctica (120 casos): acuerdo / incorrectas como correctas / correctas como incorrectas

| Variante | Con respuesta modelo | Solo material |
|---|---|---|
| Ventana de 3 palabras (primera versión) | 47 / 0 / 14 | 35 / 0 / 18 |
| Hasta el fin de la cláusula | 54 / 0 / 14 | 38 / 0 / 22 |
| + negación al final y "falso / incorrecto / lacks" | 54 / 0 / 14 | 38 / 0 / 22 |
| + "evita / impide / excepto / en lugar de / instead of" | 51 / 0 / 14 | 38 / 0 / 26 |
| **+ conectores (vigente)** | **54 / 0 / 14** | **38 / 0 / 21** |

La negación al final y "falso / incorrecto / lacks" no cambian el acervo, pero cierran los casos del revisor. Las
`incorrect_negated` detectadas en práctica pasan de 2 a 9 de 12 con respuesta modelo y de 4 a 7 con solo material.

### Examen (60 casos)

| Variante | Con respuesta modelo | Solo material |
|---|---|---|
| Ventana de 3 palabras | 25 (42 %) / 0 / 9 | 24 (40 %) / 0 / 23 |
| **Vigente** | **26 (43 %) / 0 / 9** | **24 (40 %) / 0 / 22** |

El examen ya se había mirado en la primera versión, así que esta no es una medición a ciegas: la decisión se tomó
con práctica y el examen solo confirma que ninguna incorrecta sale correcta.

### Lo que el revisor también señaló

- **Antónimos con prefijo** (`stateful` / `stateless`, `valido` / `invalido`): no se confunden. La distancia es 4 y
  2, y el máximo para palabras de 5 a 8 letras es 1. Queda un test que lo fija.
- **Idiomas distintos**: la referencia se lee con los negadores de su idioma y la respuesta con los del suyo, que es
  lo correcto. Con idiomas distintos casi no hay raíces en común y la cobertura baja; no se aprueba nada por eso.
  Apagar la negación en ese caso sería peor: los términos negados volverían a contar. Queda un test.

## Medición de la primera versión

Acervo léxico, reglas y stemmer del paso 3. Se ajustó **solo con práctica**. Antes de mirar el examen se fijó la
regla: la negación se enciende si en el examen no aprueba incorrectas ni baja el acuerdo en ningún escenario; el
peso, si sube el acuerdo del examen sin más correctas sugeridas como incorrectas. El examen se midió **una vez**,
con las cuatro variantes finales.

### Práctica (120 casos): acuerdo / incorrectas como correctas / correctas como incorrectas

| Variante | Con respuesta modelo | Solo material |
|---|---|---|
| v3 | 45 / 0 / 14 | 31 / 0 / 17 |
| N1 — negado = no cubierto | 44 / 0 / 14 | 33 / 0 / 19 |
| **N2 — polaridad de la respuesta modelo (elegida)** | **47 / 0 / 14** | **35 / 0 / 18** |
| N3 — polaridad de respuesta modelo y material | 45 / 0 / 14 | 35 / 0 / 18 |
| Peso, también sin respuesta modelo | 43 / 0 / 15 | 38 / 0 / **33** |
| Peso solo con respuesta modelo | 43 / 0 / 15 | 31 / 0 / 17 |
| N2 + peso solo con respuesta modelo | 50 / 0 / 16 | 35 / 0 / 18 |
| Variante de 54 (paso 1) | 63 / **13** / 13 | 31 / 0 / 17 |
| Variante de 54 + N2 | 63 / **8** / 13 | 35 / 0 / 18 |

### Examen (60 casos), medido una vez

| Variante | Con respuesta modelo | Solo material |
|---|---|---|
| v3 | 25 (42 %) / 0 / 9 | 22 (37 %) / 0 / 21 |
| **N2 — negación (v4)** | **25 (42 %) / 0 / 9** | **24 (40 %) / 0 / 23** |
| Peso solo con respuesta modelo | 22 (37 %) / 0 / 9 | 22 (37 %) / 0 / 21 |
| N2 + peso | 24 (40 %) / 0 / 9 | 24 (40 %) / 0 / 23 |

### Por tipo, v3 → v4 (primera versión)

| Set / escenario | `incorrect_negated` | `incorrect_with_terms` | `correct_*` sugeridas correctas |
|---|---|---|---|
| Práctica, con respuesta modelo | 0 → 2 de 12 | 1 → 4 de 12 | 20 → 17 |
| Práctica, solo material | 0 → 4 de 12 | 6 → 6 de 12 | 0 → 0 |
| Examen, con respuesta modelo | 0 → 5 de 6 | 3 → 3 de 6 | 10 → 5 |
| Examen, solo material | 4 → 6 de 6 | 6 → 6 de 6 | 0 → 0 |

### Lo que cuesta

- **Negación implícita.** (Medido con la primera versión.) "No aparecen anomalías" o "no recorre toda la tabla" dicen lo mismo que "**evita**
  anomalías" o "**evita** recorrer la tabla" de la respuesta modelo, pero el léxico ve una negación que la modelo no
  tiene. Esas correctas pasan de correcta a **parcial** (nunca a incorrecta): 3 en práctica (lp-062, lp-072,
  lp-082) y 5 en el examen (le-001, le-005, le-011, le-015, le-021). Las del examen se miraron **después** de
  decidir, solo para explicar el número; no se ajustó nada con ellas. Tratar "evitar / avoid / prevent" como
  negación es una idea para otro paso, que tendría que medirse con un examen nuevo (`exam-set-v2.jsonl`).
- Solo material, las correctas sugeridas como incorrectas suben 17 → 18 en práctica y 21 → 23 en el examen.
- Un conector corta la negación aunque coordine sustantivos: en "no elimina la redundancia y las anomalías",
  `anomalias` queda afirmado. Cortar solo con los adversativos ("pero", "sino", "but", "mas") da el mismo acuerdo en
  práctica (54 / 38), pero deja 22 correctas sugeridas como incorrectas con solo material en lugar de 21; se
  mantienen "y / e / and".
- Solo material, las correctas sugeridas como incorrectas quedan en 21 en práctica (eran 17 con v3) y 22 en el
  examen: sin respuesta modelo el léxico es más estricto.
- Costo: una pasada más sobre las palabras de la respuesta y de la referencia; sin dependencias.

## Regla vigente

- Por defecto (v4), un término clave cuenta solo si la respuesta lo usa con la polaridad de la respuesta modelo (o
  del material, sin ella): afirmado si ella lo afirma, negado si ella lo niega. Un término que ella usa de las dos
  formas cuenta de las dos.
- Un término está negado si sigue a una negación en la misma cláusula, o si la cláusula termina en una. Los signos
  de puntuación fuerte y los conectores ("y", "pero", "sino") cortan la cláusula.
- Todos los términos pesan igual. El peso por rareza existe detrás de `term-weights`, apagado, y solo corre con
  respuesta modelo.
- Ninguna incorrecta sale correcta en ningún set ni escenario, con la negación, con el peso o con los dos
  (`LexicalCorpusReportTest`).
- `CoverageCorrector.correct` sin `CoverageRules` (o con `CoverageRules.NONE`) da lo mismo que antes. No cambian
  el tutor ni `AnswerTerms`.

## Código

- Dominio: `Negation` (polaridad de cada término), `TermWeights` (frecuencia inversa), `CoverageRules` (negación,
  polaridad de la referencia y pesos) y una sobrecarga de `CoverageCorrector.correct` que los usa.
- Aplicación: `OpenAnswerCoverageProperties` (`llm.open-answer.coverage.*`), registrada en
  `OpenAnswerConfiguration`; `OpenAnswerCorrectionService` arma las `CoverageRules` y calcula la versión v4.
- `application.yml`: `negation` en `true` y `term-weights` en `false`.
- El acervo mide con los mismos valores (`LexicalCorpusReport.NEGATION` y `TERM_WEIGHTS`); `lexical/baseline.json`
  se regeneró con estos números.

## Evidencia de prueba

- `NegationTest`: negación en cada idioma, contracciones inglesas, una `t` suelta que no es contracción, falsos
  negadores, el alcance hasta el fin de la cláusula, los conectores, la negación al final y la opción ("o no"),
  "falso / incorrecto / lacks" y las raíces.
- `CoverageCorrectorTest`: los casos de contradicción del revisor (ninguno sale correcto con aceptación 0,6), una
  respuesta en otro idioma y los antónimos con prefijo.
- `TermWeightsTest`: un término en menos oraciones pesa más; el peso solo corre con respuesta modelo y la polaridad
  sale de su fuente.
- `CoverageCorrectorTest`: la polaridad de la referencia (afirmada y negada) y la cobertura ponderada.
- `OpenAnswerCorrectionServiceTest`: v4 con la detección y la negación, `-neg` y `-weighted` fuera de v4.
- `OpenAnswerCoveragePropertiesTest`: los dos interruptores, apagados sin valor.
- `LexicalCorpusReportTest`: los valores por defecto coinciden con `application.yml`; ninguna combinación aprueba
  incorrectas; el acervo no empeora contra la línea de base nueva.
- `OpenAnswerCorrectionAiIT` y `OpenAnswerCorrectionFallbackIT` esperan `open-answer-no-ai-v4` (sus textos no
  tienen negaciones: el motivo no cambia).

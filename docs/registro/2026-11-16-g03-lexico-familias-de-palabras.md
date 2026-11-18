# G03 — Raíces del corrector sin IA: familias de palabras en español, inglés y portugués

Fecha del registro: 2026-11-16. Épica G03 "Corrector de preguntas abiertas teóricas". Sigue al
[stemmer propio](2026-11-07-g03-lexico-stemmer.md) y a la [negación](2026-11-08-g03-lexico-peso-negacion.md).

> **Propuesto el 2026-11-16, pendiente de la revisión del PR.** El stemmer de los tres idiomas junta las
> familias de palabras que antes quedaban separadas. `corrector_version` pasa de `open-answer-no-ai-v3` a
> `open-answer-no-ai-v5`, y de `open-answer-no-ai-v4` (la de por defecto) a `open-answer-no-ai-v6`. Con
> respuesta modelo, la palabra del enunciado vuelve a contar si la respuesta ya cubre otros términos. Sin
> migración ni cambio de contrato: `corrector_version` es texto libre.

## Decisión anterior

`LightStemmer` solo quitaba terminaciones de plural, género y las conjugaciones más comunes. Las palabras
derivadas y los verbos de raíz irregular quedaban como términos distintos: análisis/analizar,
corrección/corregir, prueba/probar, validarlo/validar, luz/luces, condicionar/condición. En una prueba con 373
familias de palabras, solo 147 quedaban en una raíz.

## Qué se decidió en español

1. **Sufijos nuevos en tres grupos**, según cuánto confunden con otras palabras:
   - con la raíz mínima de siempre (4 letras): "-amos", "-abilidad", "-ativo", "-ución", "-misión" y los
     diptongos de volver y seguir;
   - con 5 letras (`MIN_STEM_AMBIGUOUS`): "-emos", "-imos", el futuro y el condicional plural, "-encia",
     "-ente", "-cción", "-sión", "-ional" y los diptongos de construir, entender, convertir y requerir;
   - con 6 letras (`MIN_STEM_DERIVED`): "-isis" (análisis → analiz), "-presión" y "-xión".
2. **`SpanishStemRules`**, con lo que no es un sufijo:
   - el pronombre pegado al infinitivo o al gerundio ("validarlo", "validándolos"), solo si queda un verbo de 5
     letras o más y la palabra no es una inglesa en "-erse" (reverse, universe);
   - el plural de sustantivos en "-amo" e "-imo" que parece un verbo solo pierde la "s": los terminados en
     "-ónimos" y "-ésimos" (sinónimos, milésimos), que ningún verbo usa, y una lista corta para el resto
     (reclamos, préstamos, kilogramos, legítimos). "-gramos" no va como final, por "logramos" e
     "integramos";
   - raíces fijas para verbos cortos (usar, crear, leer, extraer) y para cortar uniones falsas (siguiente y
     seguir, recurso y recursión, excepto y excepción, probable y probar, interno e internacional, proyecto y
     proyección, correcto y corregir, ración y racional, corriente y correr, comisión y comité);
   - alias de raíces irregulares (prueb → prob, pued → poder, corrig → correg, elig → elect y otras);
   - la "z" final pasa a "c" (luz y luces), con 3 letras o más y sin "zz".
3. **Un verbo en "-cionar" queda como su sustantivo**: si los sufijos dejan una raíz en "-ion", se recorta
   otra vez (condicionar y condición).
4. **Se dejan afuera a propósito**: "-aría" y "-ería" en singular (binaria), "-erá" (considera), "-iera"
   (financiera), "-ase" (subclase), "-are" (software), "-ancia" (instancia e instante), los verbos muy cortos
   (ver, dar) y los irregulares fuertes (contar, decir, poner, traer, hacer).

## Qué se decidió en inglés

1. **Sufijos nuevos**: "-ability", "-able" e "-ible"; "-ization" → "-iz" (normalization y normalize); "-ysis" →
   "-yz" (analysis y analyze); "-ification" → "-ifi"; "-izer" e "-ator"; "-olution" → "-olv"; "-eduction",
   "-oduction" e "-induction"; "-ission" → "-it"; "-ative"; "-ically" e "-icity"; "-oval", "-ival", "-osal" y
   "-usal". Con 5 letras (`MIN_STEM_AMBIGUOUS`): "-ence", "-ency", "-ent", "-ance", "-ant", "-tive" y "-sive" (no
   "-ive" tras vocal, por achieve), "-usion" → "-ud", "-ension" → "-end", "-version" → "-vert", "-ional" e "-ical".
2. **`EnglishStemRules`**: tabla de verbos y plurales irregulares (wrote, built, ran, indices, children) y de
   sustantivos de agente frecuentes en programación (parser, scheduler, compiler); raíces fijas para "-ply"
   (apply, que "-ly" dejaba en "app") y para cortar uniones falsas (important/import, positive/position,
   experience/experiment, objective/object, responsible/response, variable/vary, component/compose); alias de
   raíces (maintenance → maintain, definition → define); la "l" doble de control, cancel o model; y la "y" de
   "querying" como "queries".
3. **Se recorta otra vez** una raíz en "-ion", "-ment", "-enc" o "-anc" que deja "-ed" o "-ing" (versioned,
   implemented, referenced).
4. **Afuera**: "-er" en general (number, order, consider), "-ure" (capture), "-al" en general (general y
   generate) y la ortografía británica "-ise" (promise, precise).

## Qué se decidió en portugués

1. **Sufijos nuevos**: conjugaciones ("-amos", "-ou", "-eu", "-iu", "-ei", "-iam", infinitivo pessoal, futuro y
   condicional plural), "-bilidade", "-ativo", "-ança", "-ução" → "-u", "-dução" → "-duz", "-eção" → "-ec",
   "-ecção" → "-ect", "-erção" → "-er", "-usão" → "-u" y "-missão" → "-mit". Con 5 letras: "-emos", "-imos",
   "-ará", "-irá", "-ência", "-ente", "-ença", "-ividade", "-ional", "-ensão" → "-end", "-ersão" → "-ert" y
   "-exão" → "-ect". Con 6: "-pressão" → "-prim" y "-ese" → "-etiz".
2. **`PortugueseStemRules`**: plurales en "-imo" que parecen verbo, como en español; raíces fijas para verbos
   cortos o irregulares (usar, criar, ler, fazer, poder, trazer, constrói) y para cortar uniones falsas
   (decisão sí con decidir; projeção/projeto, comissão/comitê, experiência/experimento, racional/ração,
   internacional/interno, transação/transição, portável/porta, provável/provar, recursão/recurso,
   componente/compor); alias de raíces (corrigir y correção, proteger y proteção, estender y extensão).
3. **Un verbo en "-cionar" queda como su sustantivo en "-ção"** (funcionar y função, selecionar y seleção).
4. **Afuera**: "-erá" y "-aria" en singular, como en español; "-asse" y "-esse" (classe, interesse); "-idor"
   (servidor y servir); ver, ir, dar, ter, ser y estar.

## El enunciado, con el stemmer

Desde el 2026-11-06 las palabras del enunciado no cuentan: repetir la pregunta no suma. Con el stemmer, la
palabra del tema del enunciado ("normalizing") queda igual que la de la referencia ("normalization") y la
referencia pierde su término principal, un costo que ese registro ya había aceptado.

1. **Con respuesta modelo**, las palabras del enunciado que están en ella vuelven como términos clave
   condicionales (`llm.open-answer.key-terms.statement-terms-when-covered`, encendido por defecto):
   - suman solo si la respuesta ya cubre al menos `reject-coverage` (30 %) de los demás términos, así repetir
     la pregunta sigue sin sumar;
   - si la respuesta no las usa, no restan;
   - van con la negación: sin ella, una respuesta negada (`le-007`, con el peso encendido) salía correcta.
2. **Sin respuesta modelo no se aplica**: con el material de la búsqueda de la #510 aprobaba una incorrecta
   (`lp-108`) y no recuperaba `lp-071` ni `lp-072`, que no llegan al 30 %.
3. Solo con el idioma detectado (el stemmer): sin él, "normalizar" y "normalización" ya son términos distintos.
   v5 y v6 la incluyen; apagada, la versión suma `-nocov` (`open-answer-no-ai-v5-custom-m0-nostmt-nocov`).

## Evidencia

| Prueba | Antes | Después |
|---|---|---|
| Español: 373 familias generales en una raíz | 147 | 294 |
| Español: pares de esas familias que se juntan | 59 % | 89 % |
| Español: 99 familias de las reglas nuevas, en una raíz | 6 | 99 |
| Español: 20 pares trampa nuevos juntos por error | 5 | 2 |
| Inglés: 287 familias en una raíz | 104 | 282 |
| Inglés: pares que se juntan | 70 % | 99 % |
| Inglés: 37 pares trampa juntos por error | 1 | 0 |
| Portugués: 205 familias en una raíz | 62 | 184 |
| Portugués: pares que se juntan | 54 % | 95 % |
| Portugués: 33 pares trampa juntos por error | 6 | 3 |

- Ninguna familia empeora y no aparece ninguna unión falsa nueva. Los 3 pares trampa del portugués que siguen
  juntos ya lo estaban antes y solo cambian la vocal final (conta/conto, porta/porto, lista/listo).
- **Acervo léxico**: el acuerdo no cambia en ningún escenario y sigue sin incorrectas sugeridas como correctas.
  En examen solo con material, las correctas sugeridas como incorrectas bajan de 22 a 21 (`le-032`). Con
  inglés y portugués los totales no cambian; por dentro mejoran `lp-042` y `lp-102` y empeoran `lp-072`
  ("normalization" ahora se junta con "normalizing" del enunciado, que no cuenta) y `lp-075` (un typo dentro
  del sufijo, "dependecies", que ya no se recorta).
- **Acervo con el enunciado condicional**: práctica con respuesta modelo pasa de 54 a 58 de 120 y examen de 26
  a 30 de 60, sin incorrectas sugeridas como correctas en ninguna combinación de negación y peso. Sin respuesta
  modelo no cambia. `lexical/baseline.json` se actualiza con estos números.
- Tests: `LightStemmerTest` lee las familias de `open-answer/stemmer/<idioma>-same-term.txt` y los pares que
  tienen que quedar separados de `<idioma>-different-terms.txt` (`es`, `en` y `pt`).

- **Con la #510** (limpieza del material, ya en `develop`): su `MaterialCleanupCorpusIT` comparaba la limpieza
  contra no limpiar en la misma corrida y fallaba por un caso. Sin limpiar, el stemmer baja las correctas
  marcadas como incorrectas de 32 a 29; limpiando, quedan en 30. La diferencia son `lp-071` y `lp-072`: con la
  #510 sola, "normalization" quedaba como `normal` y coincidía de casualidad con "normal forms" de la
  respuesta; con el stemmer comparte raíz con "normalizing" del enunciado y queda afuera. No aparece ninguna
  incorrecta como correcta. La regla del enunciado no cambia: el IT pasa a un tope fijo de correctas
  marcadas como incorrectas con las dos limpiezas (práctica 30, examen 16) y la aserción de cero incorrectas
  como correctas sigue dura.

## Pendiente

- Un typo dentro de un sufijo nuevo ya no se salva con la tolerancia, porque el corrector compara raíces
  (`lp-075`). Se resolvería en `CoverageCorrector` comparando también la palabra sin recortar.

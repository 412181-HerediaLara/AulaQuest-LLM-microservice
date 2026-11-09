# G03 — Búsqueda del material por enunciado para el corrector sin IA

Fecha del registro: 2026-11-09. Épica G03 "Corrector de preguntas abiertas teóricas". Paso 6 del plan para
mejorar el léxico. Sigue al [paso 5](2026-11-08-g03-lexico-peso-negacion.md).

> **Decidido el 2026-11-09 por el responsable de LLM (Tema 07).** Sin respuesta modelo ni fragmento de origen, la
> búsqueda léxica del material por enunciado **acepta cualquier término** y ordena por coincidencia
> (`llm.open-answer.material.lexical-any-term`, **encendido por defecto**). La búsqueda del tutor (`searchTopK`) no
> cambia. Sin migración, sin dependencias y sin cambio de contrato.

## Decisión anterior

Cuando la pregunta no traía respuesta modelo ni fragmento de origen, `RagStatementMaterialSearch` buscaba el
material por el enunciado. Sin IA (o si la vectorial fallaba o no traía nada) usaba la búsqueda léxica del tutor,
`LexicalSearchPort.searchTopK`, que arma la consulta con `plainto_tsquery('spanish', enunciado)`: **exige todas las
palabras** del enunciado en el mismo fragmento.

## Motivo

Un enunciado es una pregunta, no un resumen del material: casi nunca están todas sus palabras en un fragmento. Sin
material, la corrección sale `NO_SUPPORT` ("sin material") y el docente no recibe ninguna sugerencia. La medición lo
confirma: con el material de las 18 preguntas del acervo indexado, la búsqueda actual **no encuentra nada en
ninguna**.

## Qué se decidió

1. **Un método nuevo del puerto, solo para el corrector**: `LexicalSearchPort.searchAnyTermTopK`, implementado en
   `PgLexicalIndexAdapter`. Une los términos del enunciado con OR (`to_tsquery('spanish', 'a | b | c')`), ordena por
   `ts_rank_cd` y devuelve `top-k`, con el mismo filtro que `searchTopK`: cohorte (`course_cohort_id`), documentos
   activos y documentos autorizados. Desempata por documento y orden del fragmento, así el mismo material da
   siempre el mismo resultado.
2. **`searchTopK` no cambia**, ni su SQL ni su firma: la usan el tutor, el benchmark y la recuperación del RAG. El
   método nuevo es `default` en el puerto (delega en `searchTopK`) para que los respaldos del tutor que lo
   implementan con una lambda sigan compilando sin tocarse.
3. **Sanitización** (`AnyTermQuery`, en `domain/rag`): solo pasan letras y dígitos decimales, en minúsculas y en NFC
   (una tilde escrita como marca aparte no parte la palabra). Comillas, `&`, `|`, `!`, `:`, paréntesis, `<->`, `*`,
   barras y cualquier otro signo separan palabras, así ningún enunciado rompe `to_tsquery`. Se descartan las letras
   o dígitos sueltos, se quitan los repetidos y se toman hasta 32 términos. Sin términos no se consulta la base. Las
   palabras vacías y las raíces las resuelve la configuración `spanish` de Postgres, igual que en el índice; si solo
   quedan palabras vacías, la consulta no trae nada (sin error).
4. **El piso `lexical-min-score` queda en 0.** Con OR los rangos cambian, así que se midió: ningún piso entre 0,05 y
   0,2 saca ruido, y 0,3 ya pierde el material correcto de una pregunta en español (lx02-es, score 0,286). El score
   absoluto de `ts_rank_cd` no separa el fragmento propio del ajeno. Se mantiene el filtro de instrucciones
   embebidas y de repetidos.
5. **Interruptor**: `llm.open-answer.material.lexical-any-term` (`LLM_OPEN_ANSWER_MATERIAL_ANY_TERM`), **`true`**
   por defecto. Sin valor también queda encendido; `false` vuelve a la búsqueda del tutor.
6. **`corrector_version` no cambia.** Identifica las reglas con las que se calcula la cobertura (términos clave,
   idioma, negación) y esas reglas no cambian; tampoco distingue hoy si el material vino del fragmento de origen, de
   la vectorial o de la léxica. Cambia de dónde sale el material, no cómo se corrige.

## Medición

`MaterialSearchCorpusIT` (Testcontainers, Postgres 16 con pgvector y todas las migraciones). Cada idioma es una
cohorte con el material de sus 6 preguntas de `lexical/questions.json` (un documento por pregunta, 2 fragmentos cada
uno: 12 fragmentos por cohorte). Por pregunta se busca por el enunciado con top-k 3 y se cuenta si trae un fragmento
de su pregunta, en qué posición, si sale vacía y cuántos fragmentos de otras preguntas trae (ruido). El índice es
`spanish` también para el material en inglés y portugués. El informe completo queda en
`app/target/open-answer-material-search.md`. Las tablas son de la primera corrida; la variación por empates está
más abajo.

El acervo léxico no sirve para esta medición: trae el material escrito, no lo busca. Por eso no cambia
`lexical/baseline.json`.

### Actual (todas las palabras) vs nueva (cualquier palabra)

| Idioma | Set | Preguntas | Encuentra | En posición 1 | Vacías | Ruido (fragmentos ajenos) |
|---|---|---|---|---|---|---|
| es | práctica | 4 | 0 → **4** | 0 → 4 | 4 → 0 | 0 → 4 |
| es | examen | 2 | 0 → **2** | 0 → 2 | 2 → 0 | 0 → 1 |
| en | práctica | 4 | 0 → **4** | 0 → 1 | 4 → 0 | 0 → 6 |
| en | examen | 2 | 0 → **2** | 0 → 2 | 2 → 0 | 0 → 3 |
| pt | práctica | 4 | 0 → **4** | 0 → 4 | 4 → 0 | 0 → 7 |
| pt | examen | 2 | 0 → **2** | 0 → 2 | 2 → 0 | 0 → 3 |
| **Total** | | **18** | **0 → 18** | **0 → 15** | **18 → 0** | **0 → 24** |

### Piso del score normalizado (búsqueda nueva, 6 preguntas por idioma)

| Piso | es: encuentra / ruido | en: encuentra / ruido | pt: encuentra / ruido |
|---|---|---|---|
| 0 (vigente) | 6 / 5 | 6 / 9 | 6 / 10 |
| 0,05 a 0,2 | 6 / 5 | 6 / 9 | 6 / 10 |
| 0,3 | **5** / 2 | 6 / 9 | 6 / 8 |

### Inglés y portugués con el índice `spanish`

Encuentran su material en las 6 preguntas de cada idioma, porque la consulta y el índice pasan por el mismo
stemmer español: la palabra sale igual de los dos lados. Lo que empeora es el ruido y el orden:

- Las palabras vacías del inglés y del portugués ("what", "the", "does", "uma", "que"…) no son vacías para
  `spanish` y unen el enunciado con fragmentos de otras preguntas: 9 y 10 fragmentos ajenos contra 5 en español.
- En inglés, 3 de 6 preguntas traen primero un fragmento ajeno (lx01-en, lx03-en, lx04-en); el propio queda
  segundo. En portugués y en español, el propio queda primero en todas.
- Casi todos esos casos son **empates** de score con el fragmento ajeno, y el empate se resuelve por id de
  documento, que en el test es aleatorio. En una segunda corrida, el propio quedó primero en 4 de 6 en inglés, 5 de
  6 en portugués y 6 de 6 en español (15 de 18 en las dos corridas), y el ruido total fue 23 en lugar de 24. En
  todas las corridas encuentra el material de las 18 preguntas.

El índice por idioma es el paso 7 y necesita una migración aprobada.

### Lo que cuesta

- **Ruido.** Con top-k 3 y solo 2 fragmentos propios por pregunta, el tercero es casi siempre ajeno si comparte
  una palabra. Ese fragmento entra al material: suma términos clave que el alumno no va a usar y baja la cobertura.
  Es el lado seguro (puede sugerir incorrecta una correcta, no correcta una incorrecta), pero no se midió su efecto
  en el acuerdo: hace falta un escenario del acervo que tome el material de esta búsqueda en lugar del escrito.
- Un corte relativo al mejor score (por ejemplo, quedarse con lo que llegue al 80 % del primero) sacaría parte del
  ruido en español, pero no en inglés, donde el ajeno sale primero. No se implementó: con 18 preguntas no alcanza
  para calibrarlo sin sobreajustar.
- Costo: una consulta igual a la actual con `to_tsquery` en lugar de `plainto_tsquery`, sobre el mismo índice GIN.
  Sin dependencias.

## Regla vigente

- Sin respuesta modelo ni fragmento de origen, el material se busca por el enunciado: vectorial si el curso lo
  permite; si no, o si no trae nada, léxica con **cualquier término** del enunciado, ordenada por coincidencia,
  top-k 3, piso 0, sin instrucciones embebidas ni repetidos.
- El tutor, el benchmark y la recuperación del RAG siguen con `searchTopK` (todas las palabras).
- `corrector_version` sigue en `open-answer-no-ai-v4`.

## Código

- Dominio: `AnyTermQuery` (consulta OR saneada) y `LexicalSearchPort.searchAnyTermTopK` (`default`, delega en
  `searchTopK`).
- Adaptador: `PgLexicalIndexAdapter.searchAnyTermTopK`, con `to_tsquery('spanish', ?)` y el mismo aislamiento que
  `searchTopK`.
- `RagStatementMaterialSearch` elige el método según `OpenAnswerMaterialProperties.anyTermLexicalSearch()`.
- `OpenAnswerMaterialProperties` suma `lexicalAnyTerm`; `application.yml`, `lexical-any-term` en `true`.

## Evidencia de prueba

- `MaterialSearchCorpusIT`: la medición de arriba; la búsqueda nueva encuentra al menos lo mismo que la actual y
  en español siempre trae su fragmento. Contra Postgres real, un enunciado lleno de signos de `to_tsquery` no
  falla y uno con solo palabras vacías o solo signos no trae nada.
- `AnyTermQueryTest`: orden y repetidos, todos los signos de la sintaxis de `to_tsquery`, texto vacío o solo
  signos, tilde descompuesta, dígitos y tope de términos.
- `PgLexicalIndexAdapterTest`: sin cohorte, documentos, términos o top-k no consulta; la consulta usa `to_tsquery`
  con los términos saneados y el filtro por cohorte y documento activo.
- `RagStatementMaterialSearchTest`: por defecto usa la búsqueda nueva y nunca `searchTopK`; apagado, al revés;
  encendido, el piso léxico se sigue aplicando.
- `OpenAnswerMaterialPropertiesTest`: el interruptor, encendido sin valor.
- `RagRetrievalServiceTest`: el camino léxico del tutor sigue llamando a `searchTopK` y nunca a la búsqueda nueva.

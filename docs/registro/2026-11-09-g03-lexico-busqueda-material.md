# G03 — Búsqueda del material por enunciado para el corrector sin IA

Fecha del registro: 2026-11-09. Épica G03 "Corrector de preguntas abiertas teóricas". Paso 6 del plan para
mejorar el léxico. Sigue al [paso 5](2026-11-08-g03-lexico-peso-negacion.md).

> **Decidido el 2026-11-09 por el responsable de LLM (Tema 07).** Sin respuesta modelo ni fragmento de origen, la
> búsqueda léxica del material por enunciado **acepta cualquier término** y ordena por coincidencia
> (`llm.open-answer.material.lexical-any-term`, **encendido por defecto**). La búsqueda del tutor (`searchTopK`) no
> cambia. Sin migración, sin dependencias y sin cambio de contrato.
>
> **Revisado el mismo día tras la revisión del PR #456.** Se midió el efecto en la corrección, que faltaba: con el
> material que trae la búsqueda nueva ninguna incorrecta sale correcta, y el acuerdo solo con material pasa de 0 a
> 41 de 120 en práctica. Queda encendido. Ver [Revisión del PR #456](#revisión-del-pr-456).
>
> **Segunda revisión del PR #456.** El costo es alto: sin respuesta modelo, 39 de las 60 correctas de práctica salen
> sugeridas como incorrectas. Afinar la búsqueda casi no lo baja (36 en el mejor caso) y el ajuste de fondo está en
> las reglas del corrector, que va como paso aparte. El responsable de LLM decide dejarlo encendido porque la
> sugerencia nunca decide la nota. Ver [Segunda revisión](#segunda-revisión-del-pr-456).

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
   siempre el mismo resultado. Si una implementación del puerto no la sobrescribe, el `default` exige todos los
   términos: `RagStatementMaterialSearch` deja en debug qué búsqueda corrió y en qué implementación.
2. **`searchTopK` no cambia**, ni su SQL ni su firma: la usan el tutor, el benchmark y la recuperación del RAG. El
   método nuevo es `default` en el puerto (delega en `searchTopK`) para que los respaldos del tutor que lo
   implementan con una lambda sigan compilando sin tocarse.
3. **Sanitización** (`AnyTermQuery`, en `domain/rag`): solo pasan letras y dígitos decimales, en minúsculas y en NFC
   (una tilde escrita como marca aparte no parte la palabra). Comillas, `&`, `|`, `!`, `:`, paréntesis, `<->`, `*`,
   barras y cualquier otro signo separan palabras, así ningún enunciado rompe `to_tsquery`. Se descartan las letras
   o dígitos sueltos (así "C", "R" o el "2" de "SQL 2" no cuentan, y "C#" o "C++" quedan en "c" y se descartan),
   se quitan los repetidos y se toman los **primeros 32 términos distintos**, en el orden del enunciado: un término
   del final se pierde solo si antes hay 32 distintos. Sin términos no se consulta la base. Las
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
`app/target/open-answer-material-search.md`.

Los ids de documento salen del id de la pregunta: los empates de score se resuelven por documento y así el orden no
cambia entre corridas. En la primera versión eran aleatorios y dos corridas dieron 15 preguntas con el propio
primero y 24 y 23 de ruido; con ids fijos son 13 y 25 (las tablas de abajo).

La búsqueda se mide sola y además con el corrector: las preguntas del acervo con el material que trae cada búsqueda
en lugar del escrito (ver la revisión). `lexical/baseline.json` no cambia: el acervo sigue midiendo con el material
escrito.

### Actual (todas las palabras) vs nueva (cualquier palabra)

| Idioma | Set | Preguntas | Encuentra | En posición 1 | Vacías | Ruido (fragmentos ajenos) |
|---|---|---|---|---|---|---|
| es | práctica | 4 | 0 → **4** | 0 → 4 | 4 → 0 | 0 → 4 |
| es | examen | 2 | 0 → **2** | 0 → 2 | 2 → 0 | 0 → 1 |
| en | práctica | 4 | 0 → **4** | 0 → 1 | 4 → 0 | 0 → 7 |
| en | examen | 2 | 0 → **2** | 0 → 1 | 2 → 0 | 0 → 3 |
| pt | práctica | 4 | 0 → **4** | 0 → 3 | 4 → 0 | 0 → 7 |
| pt | examen | 2 | 0 → **2** | 0 → 2 | 2 → 0 | 0 → 3 |
| **Total** | | **18** | **0 → 18** | **0 → 13** | **18 → 0** | **0 → 25** |

### Piso del score normalizado (búsqueda nueva, 6 preguntas por idioma)

| Piso | es: encuentra / ruido | en: encuentra / ruido | pt: encuentra / ruido |
|---|---|---|---|
| 0 (vigente) | 6 / 5 | 6 / 10 | 6 / 10 |
| 0,05 a 0,2 | 6 / 5 | 6 / 10 | 6 / 10 |
| 0,3 | **5** / 2 | 6 / 10 | 6 / 8 |

### Inglés y portugués con el índice `spanish`

Encuentran su material en las 6 preguntas de cada idioma, porque la consulta y el índice pasan por el mismo
stemmer español: la palabra sale igual de los dos lados. Lo que empeora es el ruido y el orden:

- Las palabras vacías del inglés y del portugués ("what", "the", "does", "uma", "que"…) no son vacías para
  `spanish` y unen el enunciado con fragmentos de otras preguntas: 10 fragmentos ajenos en cada idioma contra 5
  en español.
- En inglés, 4 de 6 preguntas traen primero un fragmento ajeno (lx01-en, lx04-en y lx05-en con el propio segundo,
  lx03-en tercero); en portugués, 1 de 6 (lx02-pt). Casi todos son **empates** de score con el fragmento ajeno. En
  español el propio queda primero en las 6.

El índice por idioma es el paso 7 y necesita una migración aprobada.

### Lo que cuesta

- **Ruido.** Con top-k 3 y solo 2 fragmentos propios por pregunta, el tercero es casi siempre ajeno si comparte
  una palabra. Ese fragmento entra al material: suma términos clave que el alumno no va a usar y baja la cobertura.
  Es el lado seguro: con el material buscado, 39 correctas de práctica salen sugeridas como incorrectas (21 con el
  material escrito) y ninguna incorrecta sale correcta. Ver la revisión.
- Un corte relativo al mejor score (por ejemplo, quedarse con lo que llegue al 80 % del primero) sacaría parte del
  ruido en español, pero no en inglés, donde el ajeno sale primero. No se implementó: con 18 preguntas no alcanza
  para calibrarlo sin sobreajustar.
- Costo: una consulta igual a la actual con `to_tsquery` en lugar de `plainto_tsquery`, sobre el mismo índice GIN.
  Sin dependencias.

## Revisión del PR #456

El revisor pidió no dejar encendida por defecto la búsqueda sin medir su efecto en la corrección: el ruido (0 → 25
fragmentos ajenos) entra al material y podría dar un falso apoyo. Se midió con `MaterialSearchCorpusIT`: los 180
casos del acervo, con las preguntas llevando como material lo que trae cada búsqueda en lugar del escrito, con las
mismas reglas que producción (`LexicalCorpusReport.measure`, v4).

Acuerdo / incorrectas como correctas / correctas como incorrectas / sin material:

| Material | Set | Con respuesta modelo | Solo material |
|---|---|---|---|
| Escrito (acervo, referencia) | práctica (120) | 54 / 0 / 14 / 0 | 38 / 0 / 21 / 0 |
| Escrito (acervo, referencia) | examen (60) | 26 / 0 / 9 / 0 | 24 / 0 / 22 / 0 |
| Búsqueda actual (todas las palabras) | práctica | 54 / 0 / 14 / 0 | 0 / 0 / 0 / **120** |
| Búsqueda actual (todas las palabras) | examen | 26 / 0 / 9 / 0 | 0 / 0 / 0 / **60** |
| **Búsqueda nueva (cualquier palabra)** | práctica | 54 / 0 / 14 / 0 | **41 / 0 / 39 / 0** |
| **Búsqueda nueva (cualquier palabra)** | examen | 26 / 0 / 9 / 0 | **19 / 0 / 19 / 0** |

- **Ninguna incorrecta sale correcta** con el material buscado, en ningún set ni escenario: el primer criterio del
  plan. El IT lo exige y falla si cambia.
- **Con respuesta modelo no cambia nada**: el material no suma términos (paso 1).
- **Solo material**, la búsqueda actual deja todo "sin material"; la nueva da 41 de 120 en práctica (más que las 38
  del material escrito) y 19 de 60 en el examen (24 con el escrito). El costo son las correctas sugeridas como
  incorrectas: 39 en práctica (21 con el escrito) y 19 en el examen (22). Antes esas respuestas no tenían ninguna
  sugerencia; ahora tienen una más estricta de lo debido, nunca una más generosa.
- Se decidió con práctica. El examen se miró una vez, con la decisión ya tomada, para el primer criterio.

Los otros puntos de la revisión:

- **Tope de 32 términos.** Se mantiene "los primeros 32 distintos" y un test lo fija. Priorizar por rareza o
  largo necesita una medición con enunciados largos que el acervo no tiene (el más largo tiene 12 términos distintos).
- **`default` del puerto.** Un test comprueba que `PgLexicalIndexAdapter` sobrescribe `searchAnyTermTopK`, y
  `RagStatementMaterialSearch` deja en debug qué búsqueda corrió y en qué implementación.
- **Términos de una letra.** Documentado en el punto 3 de "Qué se decidió".
- **`.gitattributes`.** La regla `eol=lf` para `help/*.txt` queda en este PR: sin ella el gate no pasa en Windows
  con `core.autocrlf=true` (13 errores en `HelpAdminManualParsingTest` y `HelpAdminManualChatTest`, también en
  `develop`). Es un commit propio (`fix(help)`) y se puede revertir aparte.
- **Paso 7** (índice por idioma) sigue pendiente en el plan, con migración y aprobación.

## Segunda revisión del PR #456

El revisor señaló que, solo con material, cerca de la mitad de las correctas salen sugeridas como incorrectas, y
pidió dejar explícito cómo llega esa sugerencia y quién aprueba dejarlo encendido.

- **Los números exactos.** El acervo tiene 60 correctas en práctica y 30 en el examen. Con la búsqueda nueva, solo
  con material, salen sugeridas como incorrectas **39 de 60 (65 %)** en práctica y **19 de 30** en el examen. Con
  el material escrito son 21 de 60 y 22 de 30. Antes, con la búsqueda actual, las 90 quedaban "sin material".
- **Cómo llega al docente.** En el camino sin IA la sugerencia va siempre con `needs_review: true` y el docente
  decide la nota ([registro del 2026-10-16](2026-10-16-corrector-preguntas-abiertas-en-alcance.md), P-03). La
  sugerencia es binaria (`correct`), con `review_reason` `NO_COVERAGE` o `PARTIAL_COVERAGE` y los términos
  encontrados y faltantes. Ninguna nota cambia sin el docente.
- **Se probó afinar la búsqueda**, sin cambiar el corrector (solo material; acuerdo / incorrectas como correctas
  / correctas como incorrectas):

  | Variante | Práctica | Examen |
  |---|---|---|
  | 3 fragmentos (vigente) | 41 / 0 / 39 | 19 / 0 / 19 |
  | 2 fragmentos | 41 / 0 / 38 | 18 / 0 / 19 |
  | 1 fragmento | 42 / 0 / 36 | 18 / 0 / 17 |
  | Corte al 70 %, 80 % o 90 % del mejor score | 42 / 0 / 36 | 18–19 / 0 / 17–18 |

  Con un solo fragmento, casi siempre el propio, ya no hay ruido y siguen saliendo 36: la causa principal es que
  sin respuesta modelo el corrector exige cubrir buena parte de los términos del material (con el material escrito
  ya marca 21 de 60), y con un fragmento le falta la mitad del material. No se adopta ninguna variante: 3 puntos
  no justifican un parámetro más. Se decidió con práctica; el examen solo confirma que ninguna incorrecta sale
  correcta.
- **Decisión.** El responsable de LLM (Tema 07) lo deja **encendido**: el docente pasa de no tener ninguna
  sugerencia a tener una que acierta en 41 de 120, nunca aprueba una incorrecta y siempre pasa por su revisión.
- **Pendiente, como paso aparte:** ajustar las reglas del corrector para el caso solo material (por ejemplo, el
  umbral de aceptación 0,6 que el paso 5 dejó medido, o menos términos del material), con su medición y su
  `corrector_version`.
- **El `null` del log.** `RagStatementMaterialSearch` toma un resultado nulo como lista vacía antes del log y del
  filtro, así los dos dicen lo mismo.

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

- `MaterialSearchCorpusIT`: la medición de arriba; la búsqueda nueva encuentra al menos lo mismo que la actual,
  en español siempre trae su fragmento y, corrigiendo con el material que trae, ninguna incorrecta sale correcta. Contra Postgres real, un enunciado lleno de signos de `to_tsquery` no
  falla y uno con solo palabras vacías o solo signos no trae nada.
- `AnyTermQueryTest`: orden y repetidos, todos los signos de la sintaxis de `to_tsquery`, texto vacío o solo
  signos, tilde descompuesta, dígitos, tope de términos y cuáles se quedan pasado el tope.
- `PgLexicalIndexAdapterTest`: sin cohorte, documentos, términos o top-k no consulta; la consulta usa `to_tsquery`
  con los términos saneados y el filtro por cohorte y documento activo; el adaptador sobrescribe el `default`.
- `RagStatementMaterialSearchTest`: por defecto usa la búsqueda nueva y nunca `searchTopK`; apagado, al revés;
  encendido, el piso léxico se sigue aplicando.
- `OpenAnswerMaterialPropertiesTest`: el interruptor, encendido sin valor.
- `RagRetrievalServiceTest`: el camino léxico del tutor sigue llamando a `searchTopK` y nunca a la búsqueda nueva.

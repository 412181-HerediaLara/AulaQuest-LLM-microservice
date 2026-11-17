# G03 — Material del corrector sin palabras vacías del enunciado ni encabezados

Fecha del registro: 2026-11-14. Épica G03 "Corrector de preguntas abiertas teóricas". Sigue a la
[búsqueda del material por enunciado](2026-11-09-g03-lexico-busqueda-material.md) (paso 6 del plan léxico).

> **Decidido el 2026-11-14 por el responsable de LLM (Tema 07).** Sin respuesta modelo ni fragmento de origen, la
> búsqueda léxica del material por enunciado **deja afuera las palabras vacías del enunciado**
> (`llm.open-answer.material.lexical-without-stopwords`) y el material que devuelve la búsqueda, léxica o vectorial,
> **llega sin las líneas que se repiten en muchos fragmentos de su documento**, como encabezados y pies de página
> (`llm.open-answer.material.without-repeated-lines`). Los dos interruptores quedan **encendidos por defecto**. Sin
> migración, sin dependencias y sin cambio de contrato. `corrector_version` sigue en v4: cambia el material, no las
> reglas del corrector.

## Decisión anterior

Desde el paso 6, sin respuesta modelo ni fragmento de origen, el corrector busca el material con el enunciado completo
y la búsqueda acepta cualquiera de sus palabras (`to_tsquery('spanish', 'a | b | c')`). Los términos clave son las 10
palabras más frecuentes de los fragmentos que trae, tal como están indexados.

## Motivo

El equipo probó el corrector en AulaQuest el 2026-11-11 con un apunte de la cátedra (U4, observabilidad): copiando
textualmente el PDF, la sugerencia casi siempre daba 0. Reproducido en local con el mismo apunte, extraído y partido
como en producción, aparecen dos causas en el material, independientes de la pregunta:

1. **Una palabra de la pregunta trae material de otro tema.** El índice `spanish` de Postgres no descarta "hace" ni
   "cuál"/"cuáles". En "¿Qué hace Asynchronous UpDownCounter?", `hace` (raíz `hac`) coincide con cada "hacer" de una
   clase grabada de la misma cohorte (en AulaQuest, un tutorial de Python de 547 fragmentos; en la reproducción
   local, una clase de instalación de Angular). `ts_rank_cd` no pondera por rareza, así que esa clase sale primera y
   sus palabras pasan a ser los términos clave: *dentro, hacer, voy, trabajar, instalar, carpeta, aquí*. Es la misma
   lista de "Faltan" que vio el equipo en AulaQuest.
2. **El encabezado de cada página se vuelve término clave.** Cada página del apunte empieza con "Programación IV –
   Back End Material de Estudio - U4 Pág. N". Esa línea está en 24 de los 63 fragmentos del documento, y sus palabras
   (*programación, back, end, material, estudio*) quedan entre las más frecuentes. En "Four Golden Signals", 6 de los
   10 términos eran del encabezado o basura: ninguna respuesta podía cubrirlos.

## Qué se decidió

1. **Búsqueda sin las palabras vacías del enunciado** (`StatementSearchWords`, dominio): antes de buscar se sacan las
   palabras del enunciado que son vacías para el corrector **en el idioma del enunciado** (`LanguageDetector`; sin
   señal, español). Son las mismas listas con las que el corrector ya compara las respuestas (`AnswerTerms`,
   `TermLanguage`), así que no hay lista nueva que mantener. Solo las del idioma del enunciado, no las de los tres:
   en "¿Qué hace un bucle for?", `for` es vacía en inglés pero es el término que se busca (revisión del PR #510). Las de contenido quedan escritas como en el enunciado, con tildes, porque el índice las compara así. Si
   no queda ninguna, se busca con el enunciado tal cual. Aplica a las dos búsquedas léxicas, la de cualquier término
   y la de todos.
2. **Material sin líneas repetidas** (`RepeatedLines`, dominio): una línea es encabezado o pie si aparece, sin contar
   los números (cambian de página en página), en al menos 4 fragmentos y en al menos la quinta parte de los
   fragmentos de su documento. El solapamiento entre fragmentos vecinos repite una línea en dos, nunca en cuatro, así
   que el contenido no se pierde. Una línea con menos de tres letras (un número, una viñeta) nunca cuenta, y tampoco
   una línea de código (llaves, punto y coma, `=`, corchetes, una anotación como `@Override` o una llamada como
   `map.put(`): en un apunte de código chico se repiten en cuatro fragmentos y son contenido (revisión del PR #510).
   El mail de un pie de página sí cuenta. Para
   reconocerlas se leen hasta 200 fragmentos del documento (`LexicalSearchPort.chunkTexts`, con el mismo aislamiento
   por cohorte y documento activo que la búsqueda), una sola vez por corrección aunque el documento lo traigan las
   dos búsquedas. El encabezado se repite en cada página, así que un libro largo no
   hace falta leerlo entero. Si esa lectura falla, el material sale como está: limpiar nunca deja una pregunta sin
   material. Aplica a lo que trae la búsqueda léxica y a lo que trae la vectorial.
3. **Interruptores**, encendidos por defecto, para volver atrás sin recompilar:
   `LLM_OPEN_ANSWER_MATERIAL_LEXICAL_WITHOUT_STOPWORDS` y `LLM_OPEN_ANSWER_MATERIAL_WITHOUT_REPEATED_LINES`.

No cambia: las preguntas con respuesta modelo (el material no aporta términos desde el registro 2026-11-06), las
preguntas del generador con fragmento de origen (no hay búsqueda; su fragmento queda como está), la búsqueda del tutor
y del agente, el índice y la ingesta.

## Medición

`MaterialCleanupCorpusIT` corre `RagStatementMaterialSearch` de punta a punta sobre Postgres real, con y sin las
limpiezas, y corrige solo con el material que trae. Escribe `target/open-answer-material-cleanup.md`.

**Acervo léxico** (un documento por pregunta, sin encabezados), acuerdo / incorrectas como correctas / correctas como
incorrectas / sin material:

| Variante | practice | exam |
|---|---|---|
| antes | 39/120 / 0 / 32 / 0 | 19/60 / 0 / 20 / 0 |
| sin palabras vacías | 38/120 / 0 / 28 / 0 | 20/60 / 0 / 16 / 0 |
| con las dos limpiezas | 38/120 / 0 / 28 / 0 | 20/60 / 0 / 16 / 0 |

Cada cohorte del acervo junta los documentos de todas las preguntas de un idioma, así que antes la búsqueda traía
seguido fragmentos de otro tema (REST, pruebas unitarias). Sin las palabras vacías trae los del tema: bajan las
correctas marcadas como incorrectas (32 a 28 y 20 a 16) y en practice el acuerdo baja un caso, una respuesta incorrecta
que usa los términos (inglés) que con material del tema pasa de INCORRECT a PARTIAL. Ninguna incorrecta sale correcta.
Los ids de la medición son fijos: el desempate de la búsqueda es por documento, y con ids al azar las cifras cambiaban
de una corrida a otra.

**Apunte sintético** (texto propio, no el apunte de la cátedra): 8 páginas con encabezado de cátedra y, en la misma
cohorte, una clase grabada y un resumen de otro tema. Partido con `TextChunker` como en producción. Son las cuatro
preguntas de la planilla del equipo, con 14 respuestas (copiadas, parafraseadas, listas e incorrectas). El nivel
esperado de cada una es una propuesta que tiene que revisar el docente.

| Variante | Acuerdo | Incorrectas como correctas |
|---|---|---|
| antes | 4/14 | 0 |
| sin palabras vacías | 4/14 | 0 |
| con las dos limpiezas | 8/14 | 0 |

**Apunte real de la cátedra** (corrida local con `-Dopen-answer.material-pdf=<ruta>`, extraído con Tika; el PDF no
está en el repo), solo en su cohorte: 7/14 en las tres variantes, sin incorrectas como correctas. Solo, el apunte no
cambia: las dos causas aparecen cuando la cohorte mezcla el apunte con otro material, como en AulaQuest (los "Faltan"
del equipo eran palabras del video de Python de la misma cohorte). Ese es el caso del apunte sintético.

## Lo que queda

- **Las preguntas de lista** ("¿Cuáles son los niveles de log?", "¿Cuáles son las Four Golden Signals?") siguen sin
  acuerdo. Los términos clave son los más frecuentes de los fragmentos completos, y las palabras genéricas del tema
  (*registro, mensajes, sistema*) le ganan a las que responden (*trace, debug, latencia, saturación*). El paso
  siguiente es elegir los términos por su rareza dentro del documento, o de la parte del fragmento que trata la
  pregunta, midiendo antes que no aparezcan incorrectas como correctas.
- En "¿Cuáles son las Four Golden Signals?" la búsqueda trae los fragmentos que nombran las señales, no los que
  las listan (ver la confirmación en el servidor). Lo resuelve el mismo paso siguiente: elegir el pasaje o los
  términos por rareza.
- Los parafraseos con otras palabras ("latency" por "latencia") siguen bajos: es el límite de comparar palabras.
- Las líneas repetidas de un documento se leen en cada corrección (hasta 200 fragmentos, una consulta). Con el volumen
  actual no pesa; si crece, cachearlas por documento o calcularlas en la ingesta.

## Confirmación en el servidor (2026-11-16)

Consultas de solo lectura (`default_transaction_read_only=on`) sobre la base del `llm-service` en AulaQuest, en la
cohorte del apunte. No se leyeron datos de alumnos.

- **La cohorte mezcla el apunte con otro tema.** Además del apunte (`TUP_4C_PIV_BE_TEO_U4_Observability.pdf`, 95
  fragmentos) hay un video activo de 547 fragmentos: un tutorial de Python de más de 10 horas.
- **Hoy el video le gana al apunte por una palabra vacía.** En "¿Qué hace Asynchronous UpDownCounter?", con todas las
  palabras, los tres fragmentos que trae la búsqueda son del video (`ts_rank_cd` 2,8, por "hace"). Sin las palabras
  vacías salen los fragmentos 44 y 45 del apunte, y ninguno del video. Es el caso de "copio el PDF y da 0".
- **El encabezado de página está en su propia línea** en 24 de los 95 fragmentos, por encima del umbral de la
  limpieza (19). En otros 9 quedó pegado al texto de la misma línea y no se limpia; con 24 de 33 fuera, sus
  palabras dejan de estar entre las más frecuentes.
- **En las otras tres preguntas la búsqueda ya traía el apunte**, y sin las palabras vacías trae los mismos
  fragmentos. Ahí el límite es qué términos se eligen, no qué documento sale.
- **Los 95 fragmentos no son el apunte duplicado.** Los textos son todos distintos: del 0 al 64 es el texto de las
  páginas 1 a 26, y del 65 al 94 son las tablas y diagramas de esas mismas páginas (`page_type` TABLE o DIAGRAM),
  que la ingesta extrae aparte. Por eso la reproducción local, solo con texto, tenía 63.
- **La lista de las Four Golden Signals está como texto**, en el fragmento 17 (página 9) y en la tabla del 82 (página
  8). La búsqueda trae el 13, el 79 y el 65 (página 7), que nombran las señales pero no las listan.

## Regla vigente

Sin respuesta modelo ni fragmento de origen, el material se busca con las palabras de contenido del enunciado, y los
fragmentos que llegan al corrector no tienen las líneas que se repiten en muchos fragmentos de su documento. Los dos
interruptores (`lexical-without-stopwords`, `without-repeated-lines`) están encendidos por defecto.

## Código

- `domain/openanswer/StatementSearchWords` y `domain/rag/RepeatedLines` (nuevos, dominio puro).
- `LexicalSearchPort.chunkTexts` (método `default` vacío) y su implementación en `PgLexicalIndexAdapter`.
- `RagStatementMaterialSearch`: busca con `StatementSearchWords` y limpia lo que devuelve con `RepeatedLines`.
- `OpenAnswerMaterialProperties` suma `lexicalWithoutStopwords` y `withoutRepeatedLines`; `application.yml`, los dos en
  `true`.

## Evidencia de prueba

- `StatementSearchWordsTest`, `RepeatedLinesTest`, `RagStatementMaterialSearchTest`,
  `OpenAnswerMaterialPropertiesTest`, `PgLexicalIndexAdapterTest`, `RagPortDefaultMethodsTest` y
  `LexicalCorpusReportTest`: 63 pruebas, todas en verde.
- `MaterialCleanupCorpusIT`: en verde y con cifras repetibles (dos corridas iguales). Afirma que no hay incorrectas
  como correctas en el acervo ni en el apunte, que en el acervo no suben las correctas marcadas como incorrectas y que
  el acuerdo del apunte no baja (sube de 4/14 a 8/14; desde la revisión del PR #510 no se exige una mejora estricta,
  para que un empate futuro no rompa el IT sin regresión). Con las palabras vacías solo del idioma del enunciado las
  cifras son las mismas.

Responsable: responsable de LLM (Tema 07).

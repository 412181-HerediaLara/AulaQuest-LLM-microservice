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
   clase grabada de instalación de Angular de la misma cohorte. `ts_rank_cd` no pondera por rareza, así que esa clase
   sale primera y sus palabras pasan a ser los términos clave: *dentro, hacer, voy, trabajar, instalar, carpeta,
   aquí*. Es la misma lista de "Faltan" que vio el equipo en AulaQuest.
2. **El encabezado de cada página se vuelve término clave.** Cada página del apunte empieza con "Programación IV –
   Back End Material de Estudio - U4 Pág. N". Esa línea está en 24 de los 63 fragmentos del documento, y sus palabras
   (*programación, back, end, material, estudio*) quedan entre las más frecuentes. En "Four Golden Signals", 6 de los
   10 términos eran del encabezado o basura: ninguna respuesta podía cubrirlos.

## Qué se decidió

1. **Búsqueda sin las palabras vacías del enunciado** (`StatementSearchWords`, dominio): antes de buscar se sacan las
   palabras del enunciado que son vacías para el corrector en español, inglés o portugués. Son las mismas listas con
   las que el corrector ya compara las respuestas (`AnswerTerms`, `TermLanguage`), así que no hay lista nueva que
   mantener. Las de contenido quedan escritas como en el enunciado, con tildes, porque el índice las compara así. Si
   no queda ninguna, se busca con el enunciado tal cual. Aplica a las dos búsquedas léxicas, la de cualquier término
   y la de todos.
2. **Material sin líneas repetidas** (`RepeatedLines`, dominio): una línea es encabezado o pie si aparece, sin contar
   los números (cambian de página en página), en al menos 4 fragmentos y en al menos la quinta parte de los
   fragmentos de su documento. El solapamiento entre fragmentos vecinos repite una línea en dos, nunca en cuatro, así
   que el contenido no se pierde. Una línea con menos de tres letras (un número, una viñeta) nunca cuenta. Para
   reconocerlas se leen hasta 200 fragmentos del documento (`LexicalSearchPort.chunkTexts`, con el mismo aislamiento
   por cohorte y documento activo que la búsqueda). El encabezado se repite en cada página, así que un libro largo no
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
del equipo eran palabras de la clase de Angular). Ese es el caso del apunte sintético.

## Lo que queda

- **Las preguntas de lista** ("¿Cuáles son los niveles de log?", "¿Cuáles son las Four Golden Signals?") siguen sin
  acuerdo. Los términos clave son los más frecuentes de los fragmentos completos, y las palabras genéricas del tema
  (*registro, mensajes, sistema*) le ganan a las que responden (*trace, debug, latencia, saturación*). El paso
  siguiente es elegir los términos por su rareza dentro del documento, o de la parte del fragmento que trata la
  pregunta, midiendo antes que no aparezcan incorrectas como correctas.
- En el apunte real, la lista de las Four Golden Signals parece estar en una imagen ("imagen extraída de internet"):
  ningún corrector léxico la puede leer.
- Los parafraseos con otras palabras ("latency" por "latencia") siguen bajos: es el límite de comparar palabras.
- Falta confirmar con consultas de solo lectura en el servidor de AulaQuest que los fragmentos de producción son los
  de la reproducción. En dos preguntas, el puntaje que vio el equipo no coincide con el local.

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
  el acuerdo del apunte sube.

Responsable: responsable de LLM (Tema 07).

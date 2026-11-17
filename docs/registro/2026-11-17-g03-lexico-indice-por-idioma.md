# G03 — Índice léxico del material por idioma

Fecha del registro: 2026-11-17. Épica G03 "Corrector de preguntas abiertas teóricas". Paso 7 del plan léxico.

> **Aprobado el 2026-11-17 por el responsable de LLM (Tema 07), incluida la migración V281.** El índice léxico
> del material (`rag_chunks.content_tsv`) deja de armarse siempre en `spanish`: cada fragmento guarda el idioma de
> su índice (`lexical_language`: `es`, `en` o `pt`) y la columna generada usa la configuración de texto de ese
> idioma. El idioma sale del que declara Cursos en `COURSE_MATERIAL_PUBLISHED`, sin detección automática, y solo
> con el interruptor `llm.rag.index.lexical.by-language` encendido (**apagado por defecto**). Sin cambio de
> contrato ni dependencias.

## Decisión anterior

Desde V142 (LLM-EP09-H10, ADR-025 opción B), `content_tsv` es una columna generada con
`to_tsvector('spanish', …)` y las dos búsquedas léxicas (la del tutor y la del corrector) consultan con
`plainto_tsquery('spanish', …)` / `to_tsquery('spanish', …)`.

## Motivo

Con `spanish`, un material en inglés o portugués queda con las raíces y las palabras vacías del español: el
stemmer no une *counters* con *counter*, y *the*, *is* u *of* entran al índice y suman en `ts_rank_cd`. Hoy casi
todo el material es español, pero una cátedra puede subir apuntes enteros en otro idioma.

El idioma ya llegaba: Cursos lo manda en el evento (ISO 639-1, `es` por defecto) y el listener lo valida, pero
`rag_ingestion_jobs` no tenía columna y se perdía al encolar el trabajo. Eso también dejaba sin idioma la
preferencia de subtítulos de los videos.

## Qué se decidió

1. **Migración V281** (`V281__rag_lexical_index_by_language.sql`):
   - `rag_ingestion_jobs.language VARCHAR(2)` (ISO 639-1, opcional): el idioma declarado se guarda con el trabajo.
   - `rag_chunks.lexical_language CHAR(2) NOT NULL DEFAULT 'es'` con `CHECK (es, en, pt)`.
   - `content_tsv` se recrea (Postgres 16 no deja cambiar la expresión de una columna generada) con un `CASE` sobre
     `lexical_language` que elige `spanish`, `english` o `portuguese`, y se vuelve a crear el GIN
     `rag_chunks_tsv_idx`. El `CASE` con constantes es inmutable; un cast de texto a `regconfig` no lo es.
   - Todo lo existente queda en `es`: el `tsvector` es idéntico al de antes y no hay relleno de datos.
2. **Consulta en el idioma de cada fragmento** (`PgLexicalIndexAdapter`): las dos búsquedas analizan la consulta
   con la configuración de la fila (`to_tsquery(<config de c.lexical_language>, ?)`). Una cohorte con documentos
   en varios idiomas se busca en una sola consulta; con todo en `es` es la consulta de siempre.
3. **Idioma solo del declarado**: `en` → `english`, `pt` → `portuguese`; sin idioma o con cualquier otro, español.
   No hay detección: un apunte en español con términos en inglés (*UpDownCounter*, *Golden Signals*) se declara `es`
   y queda en español, y un material con mucho código no pasa a inglés por `if`, `for` o `in`.
4. **Interruptor** `llm.rag.index.lexical.by-language` (`LLM_RAG_LEXICAL_BY_LANGUAGE`), apagado por defecto. Gobierna
   solo la ingesta: `RagMaterialIndexer` pasa el idioma del trabajo a `MaterialIndexPort.setLexicalLanguage` y
   `ConfigurableMaterialIndexer` lo aplica (`LexicalIndexPort.setLanguage`) solo encendido, con índice léxico y si no
   es español. Como la consulta usa el idioma de cada fila, apagarlo después no rompe lo ya indexado en otro idioma.
5. **Aplica a lo nuevo**: un documento existente cambia de idioma cuando Cursos vuelve a publicar el material.

No cambia: los contratos (el campo `language` ya estaba en el AsyncAPI de Cursos), el índice del manual de ayuda, la
búsqueda vectorial y las subidas sin idioma declarado (multipart, repositorios), que siguen en español.

Efecto colateral aceptado: como el idioma del trabajo ya no se pierde, los subtítulos de video prefieren el idioma
que declara Cursos, como estaba previsto.

## Medición

`LexicalIndexByLanguageCorpusIT` indexa el acervo léxico en Postgres real con V281 (una cohorte por idioma, 6
preguntas por idioma), primero todo en español y después cada documento en el idioma de su pregunta. Escribe
`target/rag-lexical-index-by-language.md`. Cifras repetibles (ids fijos, dos corridas iguales).

**Posición del fragmento propio** (top-k 3): el tutor (todas las palabras) no encuentra ninguno con enunciados
completos, antes ni después. El corrector (cualquier palabra) encuentra los 18 en los dos casos; en inglés el
fragmento propio sube al primer lugar en 4 de 6 preguntas (estaba 2.º o 3.º), y en portugués una pregunta baja del
2.º al 3.º. En español no cambia nada.

**Corrección solo con el material del corrector**, acuerdo / incorrectas como correctas / correctas como
incorrectas / sin material:

| Índice | practice | exam |
|---|---|---|
| todo en español | 41/120 / 0 / 39 / 0 | 19/60 / 0 / 19 / 0 |
| por idioma | 38/120 / 0 / 29 / 0 | 20/60 / 0 / 16 / 0 |

Por idioma (practice + exam), acuerdo / correctas como incorrectas:

| Índice | es | en | pt |
|---|---|---|---|
| todo en español | 18/60 / 16 | 23/60 / 24 | 19/60 / 18 |
| por idioma | 18/60 / 16 | 19/60 / 11 | 21/60 / 18 |

En inglés bajan mucho las correctas marcadas como incorrectas (24 a 11), y el acuerdo baja 4: el material del
tema convierte en parciales algunas incorrectas que usan sus términos, el mismo efecto que con la búsqueda sin
palabras vacías (registro 2026-11-14). En portugués el acuerdo sube 2. Ninguna incorrecta sale correcta.

**Apunte en español con términos en inglés**, declarado `es`: las tres consultas (*UpDownCounter*, logs
estructurados, Four Golden Signals) traen el mismo fragmento antes y después.

## Lo que queda

- Encenderlo cuando haya material real en inglés o portugués, y medir con ese material.
- El acervo tiene 6 preguntas por idioma: alcanza para ver la dirección, no para afinar.
- Un material sin idioma declarado (subidas multipart, repositorios) sigue en español; si hiciera falta, la subida
  podría recibir el idioma.

## Regla vigente

El índice léxico de cada fragmento usa la configuración de texto de su idioma (`lexical_language`), y la consulta
se analiza en ese mismo idioma. Con el interruptor encendido, el idioma es el que declara Cursos (`es`, `en`, `pt`;
cualquier otro, español); apagado, todo es español, como antes.

## Código

- `V281__rag_lexical_index_by_language.sql`.
- `domain/rag/LexicalLanguage` (nuevo); `LexicalIndexPort.setLanguage` y `MaterialIndexPort.setLexicalLanguage`
  (métodos `default` sin efecto).
- `PgLexicalIndexAdapter`: `setLanguage` y la consulta con la configuración de cada fragmento.
- `ConfigurableMaterialIndexer.setLexicalLanguage`, `RagMaterialIndexer` (llama después de indexar),
  `RagIndexProperties.Lexical.byLanguage`, `application.yml`.
- `RagIngestionJobRepository`: guarda y lee `language`.

## Evidencia de prueba

- `LexicalLanguageTest`, `PgLexicalIndexAdapterTest`, `RagIndexPropertiesTest`, `ConfigurableMaterialIndexerTest`,
  `RagMaterialIndexerTest`: 47 pruebas en verde.
- `LexicalIndexByLanguageCorpusIT`, `MaterialSearchCorpusIT`, `RagLexicalIndexIT` y `RagIngestionJobRepositoryIT`
  (incluye que el idioma declarado vuelve al releer el trabajo): 50 pruebas en verde.

Responsable: responsable de LLM (Tema 07).

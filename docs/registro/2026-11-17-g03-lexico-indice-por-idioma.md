# G03 — Índice léxico del material por idioma

Fecha del registro: 2026-11-17. Épica G03 "Corrector de preguntas abiertas teóricas". Paso 7 del plan léxico.

> **Aprobado el 2026-11-17 por el responsable de LLM (Tema 07), incluida la migración V286.** El índice léxico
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

1. **Migración V286** (`V286__rag_lexical_index_by_language.sql`):
   - `rag_ingestion_jobs.language VARCHAR(2)` (ISO 639-1, opcional): el idioma declarado se guarda con el trabajo.
   - `rag_chunks.lexical_language CHAR(2) NOT NULL DEFAULT 'es'` con `CHECK (es, en, pt)`.
   - `content_tsv` se recrea (Postgres 16 no deja cambiar la expresión de una columna generada) con un `CASE` sobre
     `lexical_language` que elige `spanish`, `english` o `portuguese`, y se vuelve a crear el GIN
     `rag_chunks_tsv_idx`. El `CASE` con constantes es inmutable; un cast de texto a `regconfig` no lo es.
   - Todo lo existente queda en `es`: el `tsvector` es idéntico al de antes y no hay relleno de datos.
2. **Consulta en el idioma de cada fragmento** (`PgLexicalIndexAdapter`), solo con el interruptor encendido: una
   rama por idioma, `(c.lexical_language = 'en' and c.content_tsv @@ to_tsquery('english', ?)) or …`, con la
   configuración como constante para que Postgres use el GIN `rag_chunks_tsv_idx`. Una cohorte con documentos en
   varios idiomas se busca en una sola consulta. Apagado, es la consulta de siempre, `to_tsquery('spanish', ?)`.
3. **Idioma solo del declarado**: `en` → `english`, `pt` → `portuguese`; sin idioma o con cualquier otro, español.
   No hay detección: un apunte en español con términos en inglés (*UpDownCounter*, *Golden Signals*) se declara `es`
   y queda en español, y un material con mucho código no pasa a inglés por `if`, `for` o `in`.
4. **Interruptor** `llm.rag.index.lexical.by-language` (`LLM_RAG_LEXICAL_BY_LANGUAGE`), apagado por defecto.
   Gobierna la ingesta y la consulta:
   - `RagMaterialIndexer` pasa el idioma del trabajo a `MaterialIndexPort.setLexicalLanguage`, tanto al indexar
     como al reutilizar un documento con el mismo contenido (el documento pasa al idioma de la última
     publicación). `ConfigurableMaterialIndexer` lo aplica (`LexicalIndexPort.setLanguage`) solo encendido y con
     índice léxico, también el español, para que un documento pueda volver a él si Cursos corrige el idioma.
   - Un fragmento que se suma después a un documento (la descripción de un diagrama, `addChunk`) toma el idioma
     de los que ya tenía (`LexicalIndexPort.alignLanguage`).
   - Al apagarlo, la consulta usa raíces españolas, pero los fragmentos ya indexados en inglés o portugués
     conservan su índice en ese idioma y pueden no coincidir; republicarlos con el interruptor apagado no los
     vuelve a español. Para una reversión completa, una persona debe decidir la operación de establecer
     `lexical_language` en `es` para esos fragmentos.
5. **Aplica a lo nuevo**: un documento existente cambia de idioma cuando Cursos vuelve a publicar el material.
6. **Un solo mapeo** idioma → configuración en Java (`LexicalLanguage.textSearchConfig`); el `CASE` de la migración
   lo repite y `LexicalIndexByLanguageCorpusIT` comprueba que los dos generan el mismo `tsvector`.

**Costo de la migración.** Recrear `content_tsv` reescribe `rag_chunks` y recalcula cada `tsvector` con un
`ACCESS EXCLUSIVE` sobre la tabla: mientras dura, el tutor y el corrector no pueden leer material. Y entre el
`DROP INDEX` y el `CREATE INDEX` la tabla no tiene índice léxico, aunque como todo pasa en la misma transacción de
Flyway nadie la ve en ese estado. Medido en Postgres 16 (`pgvector/pgvector:pg16`, Docker Desktop en Windows), con
una tabla con la misma columna generada y el mismo GIN y fragmentos de unos 1.000 caracteres:

| Fragmentos | Tamaño | Reescritura | GIN | Total |
|---|---|---|---|---|
| 10.000 | 17 MB | 6,0 s | 0,2 s | 6,3 s |
| 100.000 | 167 MB | 40,2 s | 1,9 s | 42,4 s |

Crece en forma lineal: en la ventana del deploy, un corte de lectura de segundos por cada diez mil fragmentos. Si
hiciera falta evitarlo, la alternativa es reemplazar la columna generada por una común que mantenga un trigger. No
se hizo porque complica la escritura de todos los fragmentos para ahorrar un corte único.

No cambia: los contratos (el campo `language` ya estaba en el AsyncAPI de Cursos), el índice del manual de ayuda, la
búsqueda vectorial y las subidas sin idioma declarado (multipart, repositorios), que siguen en español.

Efecto colateral aceptado: como el idioma del trabajo ya no se pierde, los subtítulos de video prefieren el idioma
que declara Cursos, como estaba previsto.

## Medición

`LexicalIndexByLanguageCorpusIT` indexa el acervo léxico en Postgres real con V286 (una cohorte por idioma, 6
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
- Un material sin idioma declarado sigue en español: las subidas multipart (`RagIngestionService.indexChunks`) y
  los repositorios no reciben idioma. Es intencional; si hiciera falta, la subida podría recibirlo.

## Regla vigente

El índice léxico de cada fragmento usa la configuración de texto de su idioma (`lexical_language`), y la consulta
se analiza en ese mismo idioma. Con el interruptor encendido, el idioma es el que declara Cursos (`es`, `en`, `pt`;
cualquier otro, español); apagado, la consulta es en español, como antes.

## Código

- `V286__rag_lexical_index_by_language.sql`.
- `domain/rag/LexicalLanguage` (nuevo); `LexicalIndexPort.setLanguage` y `MaterialIndexPort.setLexicalLanguage`
  (métodos `default` sin efecto).
- `PgLexicalIndexAdapter`: `setLanguage`, `alignLanguage` y la consulta por idioma con el interruptor.
- `ConfigurableMaterialIndexer.setLexicalLanguage` y `addChunk`, `RagMaterialIndexer` (después de indexar y al
  reutilizar),
  `RagIndexProperties.Lexical.byLanguage`, `application.yml`.
- `RagIngestionJobRepository`: guarda y lee `language`.

## Cambios por la revisión del PR #515

- La consulta por idioma usa el GIN (una rama por idioma, con la configuración constante) y solo con el interruptor
  encendido; apagado vuelve la consulta de antes. `LexicalIndexByLanguageCorpusIT` comprueba el plan.
- El idioma también se aplica al reutilizar un documento por hash, a los fragmentos de diagramas que se suman
  después y al español, para poder volver a él.
- Un solo mapeo idioma → configuración (`LexicalLanguage.textSearchConfig`), comparado contra el `CASE` de la
  migración.
- La migración pasó a V286 por choques de número con `develop` y con PRs abiertos, y su costo quedó medido.

## Evidencia de prueba

- `LexicalLanguageTest`, `PgLexicalIndexAdapterTest`, `RagIndexPropertiesTest`, `ConfigurableMaterialIndexerTest`,
  `RagMaterialIndexerTest`: 53 pruebas en verde.
- `LexicalIndexByLanguageCorpusIT`, `MaterialSearchCorpusIT`, `RagLexicalIndexIT` y `RagIngestionJobRepositoryIT`
  (incluye que el idioma declarado vuelve al releer el trabajo, el plan con el GIN y que la migración y
  `LexicalLanguage` arman el mismo `tsvector`): 50 pruebas en verde.

Responsable: responsable de LLM (Tema 07).

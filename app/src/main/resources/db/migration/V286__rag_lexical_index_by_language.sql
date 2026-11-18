-- G03, paso 7 del plan léxico (registro 2026-11-17): índice léxico por idioma.
--
-- Hasta acá `content_tsv` (V142) se arma siempre con la configuración `spanish`. Un material en inglés o
-- portugués queda con las raíces y las palabras vacías del español: "counters" no encuentra "counter" y
-- "the", "is" u "of" suman puntaje. Ahora cada fragmento guarda el idioma de su índice y la columna generada
-- usa la configuración de ese idioma.
--
-- Datos existentes: todo queda en 'es', así que el tsvector es idéntico al de antes. El idioma de un
-- documento nuevo sale del que declara Cursos en COURSE_MATERIAL_PUBLISHED (sin detección automática), y
-- solo con el interruptor llm.rag.index.lexical.by-language encendido.

-- Idioma declarado del material (ISO 639-1). Hasta acá se validaba al recibir el evento pero se perdía al
-- encolar el trabajo.
ALTER TABLE llm.rag_ingestion_jobs ADD COLUMN IF NOT EXISTS language VARCHAR(2)
  CHECK (language IS NULL OR language ~ '^[a-z]{2}$');

-- Idioma del índice léxico de cada fragmento.
ALTER TABLE llm.rag_chunks ADD COLUMN IF NOT EXISTS lexical_language CHAR(2) NOT NULL DEFAULT 'es'
  CHECK (lexical_language IN ('es', 'en', 'pt'));

-- Postgres 16 no permite cambiar la expresión de una columna generada: se recrea con su índice. El CASE con
-- constantes mantiene la expresión inmutable (un cast de texto a regconfig no lo es).
DROP INDEX IF EXISTS llm.rag_chunks_tsv_idx;
ALTER TABLE llm.rag_chunks DROP COLUMN content_tsv;
ALTER TABLE llm.rag_chunks ADD COLUMN content_tsv tsvector GENERATED ALWAYS AS (
  setweight(to_tsvector(CASE lexical_language WHEN 'en' THEN 'english'::regconfig
      WHEN 'pt' THEN 'portuguese'::regconfig ELSE 'spanish'::regconfig END,
    coalesce(section_title, '')), 'A') ||
  setweight(to_tsvector(CASE lexical_language WHEN 'en' THEN 'english'::regconfig
      WHEN 'pt' THEN 'portuguese'::regconfig ELSE 'spanish'::regconfig END,
    content), 'B')
) STORED;
CREATE INDEX rag_chunks_tsv_idx ON llm.rag_chunks USING GIN (content_tsv);

-- LLM-EP09-H10 (HU-A, tarea T1): índice léxico determinístico del material.
--
-- Opción B (ADR-025, decisión de diseño del spec): el artefacto léxico vive en la
-- MISMA tabla que los fragmentos vectoriales, como columna generada `tsvector`.
-- No se duplica `content` ni la identidad del chunk, y los tres caminos de
-- escritura (ingesta por referencia, subida multipart y chunks visuales) quedan
-- cubiertos sin lógica extra: al insertar la fila, Postgres genera el tsvector.
--
-- `section_title` (tarea T×) alimenta el peso 'A'; el `content` va al peso 'B'.
-- El aislamiento por cohorte sigue aplicándose por JOIN con `rag_documents`
-- (`course_cohort_id`), igual que el retrieval vectorial: no se agrega `scope_id`.
--
-- La configuración de texto `spanish` es una constante, así que la expresión es
-- inmutable y válida para una columna generada STORED.
ALTER TABLE llm.rag_chunks
  ADD COLUMN IF NOT EXISTS section_title VARCHAR(255);

ALTER TABLE llm.rag_chunks
  ADD COLUMN IF NOT EXISTS content_tsv tsvector GENERATED ALWAYS AS (
    setweight(to_tsvector('spanish', coalesce(section_title, '')), 'A') ||
    setweight(to_tsvector('spanish', content), 'B')
  ) STORED;

CREATE INDEX IF NOT EXISTS rag_chunks_tsv_idx ON llm.rag_chunks USING GIN (content_tsv);

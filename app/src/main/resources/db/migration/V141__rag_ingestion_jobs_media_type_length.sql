-- EP-09 · ampliación del contrato de material (fix/ep09-ampliar-contrato-rag).
--
-- V89 creó rag_ingestion_jobs.media_type como VARCHAR(64), pensado solo para
-- application/pdf. Los tipos MIME de Office no entran: un .docx mide 71
-- caracteres, un .pptx 73 y un .xlsx 65. En el server un .docx publicado por
-- Cursos falló en el insert ("value too long for type character varying(64)").
--
-- 255 es el largo máximo de un tipo MIME (RFC 6838: 127 + "/" + 127). Agrandar
-- un VARCHAR en PostgreSQL no reescribe la tabla ni toca los datos existentes.
ALTER TABLE llm.rag_ingestion_jobs ALTER COLUMN media_type TYPE VARCHAR(255);

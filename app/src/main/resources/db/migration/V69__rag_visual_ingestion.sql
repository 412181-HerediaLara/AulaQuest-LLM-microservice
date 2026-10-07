-- HU #3989 (tareas 3990/3994/3997): ingesta visual con clasificación por página.
--
-- 1) rag_pages: hoy NO existe; el plan original la asumía. Guarda, por página del
--    material, el tipo detectado y la ruta de extracción aplicada, más la evidencia
--    medible (caracteres, cobertura de imagen). Permite auditar por qué una página entró
--    por OCR, tabla o visión.
CREATE TABLE IF NOT EXISTS rag_pages (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  document_id UUID NOT NULL REFERENCES rag_documents(id) ON DELETE CASCADE,
  page_number INT NOT NULL,
  page_type VARCHAR(16) NOT NULL
    CHECK (page_type IN ('TEXT', 'SCANNED_TEXT', 'TABLE', 'FIGURE', 'DIAGRAM')),
  extraction_route VARCHAR(24) NOT NULL
    CHECK (extraction_route IN ('TEXT', 'OCR', 'TABLE_EXTRACTION', 'VISION')),
  character_count INT NOT NULL DEFAULT 0,
  image_area_ratio DOUBLE PRECISION NOT NULL DEFAULT 0,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (document_id, page_number)
);
CREATE INDEX IF NOT EXISTS rag_pages_document_idx ON rag_pages (document_id);

-- 2) Chunks visuales: tipo de página de origen y referencia al objeto de la imagen
--    (bucket/key), nunca el binario en Postgres. Aditivo y nullable: las filas
--    anteriores siguen siendo válidas.
ALTER TABLE rag_chunks
  ADD COLUMN IF NOT EXISTS page_type VARCHAR(16),
  ADD COLUMN IF NOT EXISTS image_ref TEXT;

-- 3) Referencia + hash del material en el almacenamiento de objetos (opción A del
--    doc 12 §4): llm-service deja de depender del PDF en BYTEA. Aditivo y nullable.
ALTER TABLE rag_documents
  ADD COLUMN IF NOT EXISTS content_hash VARCHAR(64),
  ADD COLUMN IF NOT EXISTS object_ref TEXT;

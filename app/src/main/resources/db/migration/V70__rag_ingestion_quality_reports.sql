-- HU #3989 (tarea 3995): reporte de calidad de la ingesta por versión de material.
-- Determinístico y barato (doc 12 §11). Aditivo: no toca tablas existentes.
CREATE TABLE IF NOT EXISTS rag_quality_reports (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  document_id UUID NOT NULL REFERENCES rag_documents(id) ON DELETE CASCADE,
  course_cohort_id UUID NOT NULL,
  content_id VARCHAR(255),
  version INT NOT NULL DEFAULT 1,
  pages INT NOT NULL,
  chars_per_page_avg DOUBLE PRECISION NOT NULL,
  non_printable_ratio DOUBLE PRECISION NOT NULL,
  pages_without_text INT NOT NULL,
  threshold_value INT NOT NULL,
  passed BOOLEAN NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS rag_quality_reports_document_idx
  ON rag_quality_reports (document_id, created_at DESC);

-- Dedup de contenido por cohorte (spec dedup RAG, Fase 2): enlace
-- material→documento. Un documento puede estar referenciado por varios
-- content_id (mismo contenido); el material se resuelve por su enlace y el
-- documento se retira recién cuando no le quedan enlaces activos.
CREATE TABLE IF NOT EXISTS rag_material_documents (
  course_cohort_id UUID NOT NULL,
  content_id       VARCHAR(255) NOT NULL,
  document_id      UUID NOT NULL REFERENCES rag_documents(id) ON DELETE CASCADE,
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (course_cohort_id, content_id, document_id)
);

CREATE INDEX IF NOT EXISTS rag_material_documents_document_idx
  ON rag_material_documents (document_id);

-- Backfill de los materiales ya indexados: cada documento no retirado con
-- content_id queda enlazado a su material, para no perder el retiro existente.
INSERT INTO rag_material_documents (course_cohort_id, content_id, document_id)
SELECT course_cohort_id, content_id, id
FROM rag_documents
WHERE content_id IS NOT NULL AND retired_at IS NULL
ON CONFLICT DO NOTHING;

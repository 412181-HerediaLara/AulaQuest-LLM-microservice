-- Dedup de contenido por cohorte (spec dedup RAG, Fase 2): enlace
-- material→documento. Un documento puede estar referenciado por varios
-- content_id (mismo contenido); el material se resuelve por su enlace y el
-- documento se retira recién cuando no le quedan enlaces activos.
--
-- IMPORTANTE: este paso corre ANTES de retirar los duplicados (V159) y enlaza
-- CADA content_id al documento canónico de su huella, incluidos los materiales
-- cuyos documentos V159 va a retirar. Así ningún material duplicado queda sin
-- enlace (perder su contenido al retirar el canónico).
CREATE TABLE IF NOT EXISTS rag_material_documents (
  course_cohort_id UUID NOT NULL,
  content_id       VARCHAR(255) NOT NULL,
  document_id      UUID NOT NULL REFERENCES rag_documents(id) ON DELETE CASCADE,
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (course_cohort_id, content_id, document_id)
);

CREATE INDEX IF NOT EXISTS rag_material_documents_document_idx
  ON rag_material_documents (document_id);

-- Backfill por huella: cada content_id → documento canónico (el más antiguo) de
-- su (cohorte, content_hash). Cubre duplicados (content_id sin documento propio).
INSERT INTO rag_material_documents (course_cohort_id, content_id, document_id)
SELECT DISTINCT d.course_cohort_id, d.content_id,
       (SELECT c.id FROM rag_documents c
        WHERE c.course_cohort_id = d.course_cohort_id AND c.content_hash = d.content_hash
          AND c.retired_at IS NULL
        ORDER BY c.uploaded_at ASC, c.id ASC LIMIT 1)
FROM rag_documents d
WHERE d.content_id IS NOT NULL AND d.retired_at IS NULL AND d.content_hash IS NOT NULL
ON CONFLICT DO NOTHING;

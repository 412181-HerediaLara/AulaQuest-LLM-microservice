-- Dedup de contenido por cohorte (spec dedup RAG, Fase 2): si el mismo contenido
-- se indexó con otro content_id, se deja un solo documento activo por huella.
--
-- 1) Retira los duplicados activos por (course_cohort_id, content_hash),
--    conservando como canónico el activo más antiguo (uploaded_at, id). Los
--    chunks quedan por FK; el documento se puede auditar.
UPDATE rag_documents d
SET active = false, retired_at = now()
WHERE d.active = true
  AND d.content_hash IS NOT NULL
  AND EXISTS (
    SELECT 1
    FROM rag_documents k
    WHERE k.course_cohort_id = d.course_cohort_id
      AND k.content_hash = d.content_hash
      AND k.active = true
      AND k.id <> d.id
      AND (k.uploaded_at, k.id) < (d.uploaded_at, d.id)
  );

-- 2) Garantía dura: a lo sumo un documento activo por (cohorte, huella). La
--    creación falla si quedaran duplicados activos (mismo patrón que V75), por
--    eso el paso 1 va primero. Los documentos sin huella (subidas directas
--    previas a content_hash) quedan fuera.
CREATE UNIQUE INDEX IF NOT EXISTS rag_documents_one_active_content_idx
  ON rag_documents (course_cohort_id, content_hash)
  WHERE active AND content_hash IS NOT NULL;

-- Dedup de contenido (Fase 2): la activación pasa a ser por material (enlace),
-- no por documento. Un documento puede estar compartido por varios content_id
-- (mismo contenido); la versión servida de cada material la indica su enlace
-- activo. Así el Shadow Indexing de un material no desactiva el contenido que
-- otro material comparte.
ALTER TABLE rag_material_documents
  ADD COLUMN IF NOT EXISTS active boolean NOT NULL DEFAULT true;

-- A lo sumo un enlace activo por material: la versión que ese material sirve.
CREATE UNIQUE INDEX IF NOT EXISTS rag_material_documents_one_active_idx
  ON rag_material_documents (course_cohort_id, content_id)
  WHERE active;

-- Backfill: el enlace activo de cada material es el que apunta a su documento
-- activo (los enlaces a versiones inactivas quedan desactivados).
UPDATE rag_material_documents l
SET active = COALESCE(
  (SELECT d.active FROM rag_documents d WHERE d.id = l.document_id), false);

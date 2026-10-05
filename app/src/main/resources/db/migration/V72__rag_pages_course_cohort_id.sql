-- HU #3989 (revisión PR #81): rag_pages debe llevar la cohorte propietaria como
-- clave de partición (AGENTS.md §2), igual que rag_documents. Hoy se llega solo
-- por document_id, lo que obliga a resolver la cohorte con un join.
ALTER TABLE rag_pages
  ADD COLUMN IF NOT EXISTS course_cohort_id UUID;

UPDATE rag_pages p
SET course_cohort_id = d.course_cohort_id
FROM rag_documents d
WHERE p.document_id = d.id
  AND p.course_cohort_id IS NULL;

ALTER TABLE rag_pages
  ALTER COLUMN course_cohort_id SET NOT NULL;

CREATE INDEX IF NOT EXISTS rag_pages_course_cohort_idx
  ON rag_pages (course_cohort_id);

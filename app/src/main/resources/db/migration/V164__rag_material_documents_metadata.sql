-- Dedup de contenido, metadata por material (híbrido A+C): la unidad y el tema
-- son atributos del material, no del archivo canónico. Un mismo documento puede
-- servir a varios materiales de unidades distintas; cada enlace conserva su
-- propia metadata y el documento canónico solo se actualiza cuando no está
-- compartido (ver RagDocumentRepository.linkMaterial).
ALTER TABLE llm.rag_material_documents
  ADD COLUMN IF NOT EXISTS file_name TEXT,
  ADD COLUMN IF NOT EXISTS unit TEXT,
  ADD COLUMN IF NOT EXISTS topic TEXT;

-- Backfill: los enlaces existentes heredan la metadata que hoy vive en el
-- documento canónico, sin perder los valores ya presentes en el enlace.
UPDATE llm.rag_material_documents l
SET file_name = COALESCE(l.file_name, d.file_name),
    unit = COALESCE(l.unit, d.unit),
    topic = COALESCE(l.topic, d.topic)
FROM llm.rag_documents d
WHERE d.id = l.document_id;

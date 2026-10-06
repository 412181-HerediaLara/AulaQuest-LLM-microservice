-- HU #4008 (revisión PR #81): distinguir un material retirado de una versión
-- reemplazada por Shadow Indexing. Hoy ambos quedan con active=false, así que
-- activate() podía reactivar un material dado de baja. retired_at marca el retiro
-- explícito; activate() lo rechaza.
ALTER TABLE rag_documents
  ADD COLUMN IF NOT EXISTS retired_at TIMESTAMPTZ;

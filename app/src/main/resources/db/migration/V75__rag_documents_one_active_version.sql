-- HU #3978, tarea #3980: una versión de material es una fila de rag_documents (content_id + version,
-- con sus rag_chunks), y su estado se deriva de esa fila y de rag_ingestion_jobs con la máquina de
-- estados de domain/rag (#3981). No se crea una tabla de versiones aparte para no duplicar ese estado.
-- Este índice garantiza en la base que un material tiene como mucho una versión activa por cohorte
-- (dos activaciones simultáneas no pueden dejar dos activas) y resuelve la consulta de la versión
-- activa de un material. Los materiales sin content_id (subidas directas) quedan fuera.
-- Si la base ya tuviera dos versiones activas del mismo material, la migración falla en vez de elegir
-- una a ciegas: hay que resolverlo a mano antes de aplicarla.
CREATE UNIQUE INDEX IF NOT EXISTS rag_documents_one_active_version_idx
  ON rag_documents (course_cohort_id, content_id)
  WHERE active AND content_id IS NOT NULL;

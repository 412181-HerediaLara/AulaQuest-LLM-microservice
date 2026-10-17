-- T09 (auditoría EP-09): el tipo de página de un fragmento nunca debe quedar como
-- cadena vacía. Los fragmentos sin clasificación usan NULL; los clasificados, un
-- valor explícito del vocabulario de PageType.
--
-- 1) Normaliza las filas históricas con '' a NULL.
UPDATE llm.rag_chunks SET page_type = NULL WHERE page_type = '';

-- 2) Impide que vuelva a entrar una cadena vacía (defensa en profundidad además de
--    la normalización en PgVectorStoreAdapter).
ALTER TABLE llm.rag_chunks
  ADD CONSTRAINT rag_chunks_page_type_not_blank
  CHECK (page_type IS NULL OR page_type <> '');

-- Cuaderno del alumno (SDD 18): fallos seguidos del reindexado de cada fuente propia.
-- Vive en la fila para que el tope de intentos valga para todas las réplicas y
-- sobreviva a los reinicios. Vuelve a 0 cuando la fuente se vectoriza bien o cambia.

ALTER TABLE llm.notebook_sources
  ADD COLUMN reindex_attempts INTEGER NOT NULL DEFAULT 0;

-- Ensayo del modelo por caso del golden set: la nota que pondría el evaluador al
-- caso propuesto. Se muestra aparte y nunca es referencia. Aditiva: las filas
-- existentes y los casos de un bundle del docente quedan en NULL.

ALTER TABLE llm.golden_set_cases
  ADD COLUMN rehearsal_scores JSONB NULL
  CHECK (rehearsal_scores IS NULL OR jsonb_typeof(rehearsal_scores) = 'object');

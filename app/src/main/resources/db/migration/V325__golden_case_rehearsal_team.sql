-- Conserva el detalle del ensayo del equipo para la revisión del caso.
ALTER TABLE llm.golden_set_cases
  ADD COLUMN rehearsal_team JSONB NULL
  CHECK (rehearsal_team IS NULL OR jsonb_typeof(rehearsal_team) = 'object');

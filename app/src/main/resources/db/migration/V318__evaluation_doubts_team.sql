-- Evaluador sostenible (core-eval, R2): evidencia del equipo en la duda.
-- Cuando el equipo (A, B y árbitro) deja una nota en duda, el docente necesita ver qué dijo cada
-- miembro. La columna guarda, por dimensión, el nivel, el puntaje y la cita de A y de B, y la
-- decisión del árbitro: {"<dimensión>": {"a": {"level", "score", "quote"}, "b": {...},
-- "arbiter": {"decision", "rule", "reason"}}}.
-- Nullable y aditiva: las dudas por inestabilidad registradas antes (o sin B) no la tienen.
-- Número definitivo V304 (reparto del plan de ejecución del evaluador sostenible).

ALTER TABLE llm.evaluation_doubts
  ADD COLUMN team JSONB
    CONSTRAINT evaluation_doubts_team_chk CHECK (team IS NULL OR jsonb_typeof(team) = 'object');

COMMENT ON COLUMN llm.evaluation_doubts.team IS
  'Evidencia del equipo por dimensión: nivel, puntaje y cita de A y de B, y decisión del árbitro; nula si no corrió el equipo.';

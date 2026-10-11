ALTER TABLE llm.calibration_runs ADD COLUMN skills_version VARCHAR(64);

COMMENT ON COLUMN llm.calibration_runs.skills_version IS
  'SHA-256 del conjunto de skills activas del curso con el que corrió la corrida modular; NULL si no aplica o es anterior a esta columna.';

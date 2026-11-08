-- Marca si la corrida se calibró con las instrucciones docentes. Las corridas que ya
-- existen se calibraron sin ellas, así que quedan en false y el curso sigue corrigiendo
-- como hasta ahora. Las corridas nuevas las llevan: el default pasa a true y ningún
-- INSERT necesita cambiar. No modifica ni borra filas existentes.
ALTER TABLE llm.calibration_runs
  ADD COLUMN teacher_prompt_calibrated BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE llm.calibration_runs
  ALTER COLUMN teacher_prompt_calibrated SET DEFAULT TRUE;

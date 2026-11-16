-- Retira el grupo de estabilidad: la unidad de calibración es una sola corrida
-- (la mediana de 3 repeticiones por caso ya da la estabilidad).
-- El estado de cada corrida es independiente del grupo: una corrida que quedó
-- en RUNNING no se modifica acá.

DROP INDEX IF EXISTS llm.calibration_runs_stability_group_ordinal_unique;
ALTER TABLE llm.calibration_runs DROP CONSTRAINT IF EXISTS calibration_runs_stability_group_id_fkey;
ALTER TABLE llm.calibration_runs DROP COLUMN IF EXISTS stability_ordinal;
ALTER TABLE llm.calibration_runs DROP COLUMN IF EXISTS stability_group_id;
DROP TABLE IF EXISTS llm.calibration_stability_groups;

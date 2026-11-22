-- KD2/KD8: retiro del mecanismo viejo de overlays de desafío. Desde V299 la
-- calibración propia de un desafío se registra por su borrador
-- (challenge_subcalibration_runs.draft_id) y ya nada lee ni escribe los
-- overlays, sus skills, los conflictos de rebase, las tareas de cascada ni las
-- derivaciones de Golden Set ligadas a un overlay.
--
-- Nada se borra a ciegas: si alguna de esas tablas tiene filas, o queda una
-- corrida propia sin borrador, la migración aborta para no perder datos de un
-- entorno que sí los tenga. En producción no hay filas.

DO $guard$
DECLARE
  retired TEXT;
  total BIGINT;
BEGIN
  FOREACH retired IN ARRAY ARRAY[
    'golden_set_derivations',
    'calibration_rebase_conflicts',
    'calibration_cascade_tasks',
    'challenge_calibration_overlay_skills',
    'challenge_calibration_overlays'] LOOP
    EXECUTE format('SELECT count(*) FROM llm.%I', retired) INTO total;
    IF total > 0 THEN
      RAISE EXCEPTION 'V300 abortada: llm.% tiene % fila(s) del mecanismo viejo de overlays; migralas o revisalas antes de retirarlo',
        retired, total;
    END IF;
  END LOOP;

  SELECT count(*) INTO total FROM llm.challenge_subcalibration_runs WHERE draft_id IS NULL;
  IF total > 0 THEN
    RAISE EXCEPTION 'V300 abortada: llm.challenge_subcalibration_runs tiene % corrida(s) propia(s) sin draft_id (ligadas solo a un overlay)',
      total;
  END IF;
END
$guard$;

-- Hijas primero, según el orden de sus FK hacia llm.challenge_calibration_overlays.
DROP TABLE llm.golden_set_derivations;
DROP TABLE llm.calibration_rebase_conflicts;
DROP TABLE llm.calibration_cascade_tasks;
DROP TABLE llm.challenge_calibration_overlay_skills;

-- La corrida propia queda ligada solo a su borrador. Al caer overlay_id caen
-- también su FK y UNIQUE (overlay_id, calibration_run_id).
ALTER TABLE llm.challenge_subcalibration_runs
  DROP CONSTRAINT challenge_subcalibration_runs_origin_chk;

ALTER TABLE llm.challenge_subcalibration_runs
  DROP COLUMN overlay_id;

ALTER TABLE llm.challenge_subcalibration_runs
  ALTER COLUMN draft_id SET NOT NULL;

DROP INDEX llm.challenge_subcalibration_runs_draft_idx;
CREATE INDEX challenge_subcalibration_runs_draft_idx
  ON llm.challenge_subcalibration_runs (draft_id);

DROP TABLE llm.challenge_calibration_overlays;

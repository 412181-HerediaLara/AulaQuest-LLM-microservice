ALTER TABLE llm.active_calibrations
  ADD COLUMN activation_id UUID NOT NULL DEFAULT gen_random_uuid();

CREATE UNIQUE INDEX active_calibrations_activation_id_uq
  ON llm.active_calibrations (activation_id);

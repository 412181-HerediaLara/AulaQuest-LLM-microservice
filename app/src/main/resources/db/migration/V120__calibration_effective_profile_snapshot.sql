ALTER TABLE llm.calibration_runs
  ADD COLUMN profile_snapshot_id UUID
    REFERENCES llm.evaluation_profile_snapshots(id) ON DELETE RESTRICT;

CREATE INDEX calibration_runs_profile_snapshot_idx
  ON llm.calibration_runs (profile_snapshot_id)
  WHERE profile_snapshot_id IS NOT NULL;

-- Una fila agotada perdió el transcript por privacidad y espera al reenvío del origen.
ALTER TABLE llm.skill_incident_reprocessing_runs
  ALTER COLUMN status TYPE VARCHAR(32),
  DROP CONSTRAINT skill_incident_reprocessing_runs_status_check,
  ADD CONSTRAINT skill_incident_reprocessing_runs_status_check
    CHECK (status IN ('PENDING', 'RUNNING', 'AWAITING_ORIGIN_RESEND', 'COMPLETED', 'FAILED'));

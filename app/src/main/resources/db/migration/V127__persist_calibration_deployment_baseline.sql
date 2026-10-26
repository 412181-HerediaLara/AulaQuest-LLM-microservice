ALTER TABLE llm.active_calibrations
  ADD COLUMN deployment_provider VARCHAR(120),
  ADD COLUMN deployment_model VARCHAR(160),
  ADD COLUMN deployment_model_version VARCHAR(160),
  ADD COLUMN deployment_provider_fingerprint VARCHAR(255);

UPDATE llm.active_calibrations a
SET deployment_provider = c.provider_key,
    deployment_model = d.model_id,
    deployment_model_version = d.model_version,
    deployment_provider_fingerprint = r.provider_fingerprint
FROM llm.calibration_runs r
JOIN llm.model_deployments d ON d.id = r.model_deployment_id
JOIN llm.provider_credentials c ON c.id = d.credential_id
WHERE a.calibration_run_id = r.id;

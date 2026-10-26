CREATE TABLE llm.model_deployment_fingerprint_observations (
  deployment_id UUID PRIMARY KEY REFERENCES llm.model_deployments(id) ON DELETE CASCADE,
  last_provider_fingerprint VARCHAR(255),
  last_observed_at TIMESTAMPTZ NOT NULL,
  observation_count BIGINT NOT NULL CHECK (observation_count > 0)
);

COMMENT ON TABLE llm.model_deployment_fingerprint_observations IS
  'Latest fingerprint reported by successful provider calls and total successful observations.';

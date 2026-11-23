-- Tool calling verified per deployment, next to chat_verified_at. The code agent
-- sends tools to the model; a model that answers the call as plain text instead of
-- a structured tool call leaks it to the student. A deployment is assigned to a
-- function that uses tools only after a probe obtained a valid tool call from it.
-- The seal is bound to the configuration that was probed: tool_calls_verified_config
-- holds a fingerprint (sha256) of the provider, credential public configuration (base
-- URL included), model id and version. When any of them changes the fingerprint no
-- longer matches and the deployment counts as unverified again.
-- Additive and nullable: existing deployments and assignments are not touched.

ALTER TABLE llm.model_deployments
  ADD COLUMN tool_calls_verified_at TIMESTAMPTZ,
  ADD COLUMN tool_calls_verified_config TEXT;

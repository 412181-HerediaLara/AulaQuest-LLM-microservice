CREATE TABLE llm.function_model_backups (
  function VARCHAR(32) NOT NULL REFERENCES llm.function_model_config(function) ON DELETE CASCADE,
  priority SMALLINT NOT NULL CHECK (priority BETWEEN 1 AND 2),
  model_deployment_id UUID NOT NULL REFERENCES llm.model_deployments(id) ON DELETE RESTRICT,
  PRIMARY KEY (function, priority),
  UNIQUE (function, model_deployment_id)
);

CREATE INDEX function_model_backups_function_priority_idx
  ON llm.function_model_backups(function, priority);

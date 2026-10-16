-- ADR-027 §4: cada curso puede reemplazar el modelo de una función (tutor, moderador, evaluador,
-- embeddings). Sin fila, el curso usa la configuración global de llm.function_model_config. Volver
-- a la global es borrar la fila. Mismos nombres de función que la tabla global (en minúscula).

CREATE TABLE llm.course_function_model_config (
  course_cohort_id    UUID        NOT NULL,
  function            VARCHAR(32) NOT NULL
    CHECK (function IN ('tutor', 'evaluator', 'moderator', 'embedding')),
  model_deployment_id UUID        NOT NULL REFERENCES llm.model_deployments(id) ON DELETE RESTRICT,
  enabled             BOOLEAN     NOT NULL DEFAULT true,
  -- El evaluador de un curso no se usa hasta pasar la calibración del curso (ADR-018).
  activation_state    VARCHAR(24) NOT NULL DEFAULT 'ACTIVE'
    CHECK (activation_state IN ('ACTIVE', 'PENDING_CALIBRATION')),
  updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_by_user_id  UUID,
  PRIMARY KEY (course_cohort_id, function)
);

CREATE TABLE llm.course_function_model_backups (
  course_cohort_id    UUID        NOT NULL,
  function            VARCHAR(32) NOT NULL,
  priority            SMALLINT    NOT NULL CHECK (priority BETWEEN 1 AND 2),
  model_deployment_id UUID        NOT NULL REFERENCES llm.model_deployments(id) ON DELETE RESTRICT,
  PRIMARY KEY (course_cohort_id, function, priority),
  UNIQUE (course_cohort_id, function, model_deployment_id),
  FOREIGN KEY (course_cohort_id, function)
    REFERENCES llm.course_function_model_config (course_cohort_id, function) ON DELETE CASCADE
);

CREATE INDEX course_function_model_config_deployment_idx
  ON llm.course_function_model_config (model_deployment_id);
CREATE INDEX course_function_model_backups_deployment_idx
  ON llm.course_function_model_backups (model_deployment_id);

-- Key personal del docente (alcance USER, "Mis keys"), decisión del 2026-10-21: la key vive en la
-- cuenta del docente y él la activa por curso, solo para el generador (lo que genera para sí mismo)
-- y para el tutor de los alumnos de ese curso. Todo lo demás sale con la key del sistema.
--
-- El generador se activa por docente; el tutor es uno solo por curso (la última activación
-- reemplaza a la anterior). Que el modelo sea de una key USER del mismo owner_user_id lo valida el
-- servicio con lock: la base no lo puede expresar sin un trigger.
CREATE TABLE llm.personal_key_course_activation (
  owner_user_id       UUID        NOT NULL,
  course_cohort_id    UUID        NOT NULL,
  function            VARCHAR(32) NOT NULL CHECK (function IN ('generator', 'tutor')),
  model_deployment_id UUID        NOT NULL REFERENCES llm.model_deployments(id) ON DELETE CASCADE,
  enabled             BOOLEAN     NOT NULL DEFAULT true,
  updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (owner_user_id, course_cohort_id, function)
);

CREATE UNIQUE INDEX personal_key_course_activation_one_tutor_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'tutor';

CREATE INDEX personal_key_course_activation_deployment_idx
  ON llm.personal_key_course_activation (model_deployment_id);

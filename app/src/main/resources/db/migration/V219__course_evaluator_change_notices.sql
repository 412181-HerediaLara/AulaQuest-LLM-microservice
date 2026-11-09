-- Cuando el admin cambia el evaluador global, los cursos que ya usan IA y lo seguían quedan
-- fijados en el que venían usando (course_function_model_config) y reciben este aviso, uno
-- solo pendiente por curso: lo cierran KEEP (se quedan) o SWITCH (pasan al nuevo, pendiente
-- de calibración). EXPIRED lo cierra el sistema si el modelo ofrecido ya no sirve.
CREATE TABLE llm.course_evaluator_change_notices (
  id                    UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id      UUID        NOT NULL,
  kept_deployment_id    UUID        NOT NULL REFERENCES llm.model_deployments(id) ON DELETE RESTRICT,
  offered_deployment_id UUID        NOT NULL REFERENCES llm.model_deployments(id) ON DELETE RESTRICT,
  created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
  created_by_user_id    UUID,
  resolved_at           TIMESTAMPTZ,
  resolved_by_user_id   UUID,
  decision              VARCHAR(16) CHECK (decision IN ('KEEP', 'SWITCH', 'EXPIRED')),
  CHECK ((resolved_at IS NULL) = (decision IS NULL))
);

CREATE UNIQUE INDEX course_evaluator_change_notices_one_pending
  ON llm.course_evaluator_change_notices (course_cohort_id) WHERE resolved_at IS NULL;

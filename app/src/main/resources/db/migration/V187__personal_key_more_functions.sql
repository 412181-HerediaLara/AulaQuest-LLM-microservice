-- Key personal del docente en más funciones de IA (plan personal-key-mas-funciones, A1): además del
-- generador de teóricos y el tutor (V175), el clasificador del tutor (moderator), el generador de
-- prácticos (authoring), el corrector de prácticos (practical_grader), el corrector de abiertas
-- (open_answer_grader) y el @agente (agent). 'evaluator' se admite desde ya para el uso de los
-- evaluadores con el mismo modelo calibrado, así no se migra dos veces.
--
-- El generador sigue siendo uno por docente; cada uso nuevo es uno solo por curso (la última
-- activación reemplaza a la anterior), como el tutor. Solo amplía el CHECK y suma índices: no crea
-- filas ni modifica datos existentes.
ALTER TABLE llm.personal_key_course_activation
  DROP CONSTRAINT personal_key_course_activation_function_check;
ALTER TABLE llm.personal_key_course_activation
  ADD CONSTRAINT personal_key_course_activation_function_check
  CHECK (function IN ('generator', 'tutor', 'moderator', 'authoring', 'practical_grader',
    'open_answer_grader', 'agent', 'evaluator'));

CREATE UNIQUE INDEX personal_key_course_activation_one_moderator_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'moderator';
CREATE UNIQUE INDEX personal_key_course_activation_one_authoring_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'authoring';
CREATE UNIQUE INDEX personal_key_course_activation_one_practical_grader_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'practical_grader';
CREATE UNIQUE INDEX personal_key_course_activation_one_open_answer_grader_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'open_answer_grader';
CREATE UNIQUE INDEX personal_key_course_activation_one_agent_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'agent';
CREATE UNIQUE INDEX personal_key_course_activation_one_evaluator_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'evaluator';

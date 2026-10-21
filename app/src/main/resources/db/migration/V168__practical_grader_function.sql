-- Suma la función del evaluador de desafíos prácticos
-- (asignable global y por curso, separada de EVALUATOR).
ALTER TABLE llm.function_model_config
  DROP CONSTRAINT function_model_config_function_check;
ALTER TABLE llm.function_model_config
  ADD CONSTRAINT function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator',
    'generator', 'embedding', 'practical_grader'));

ALTER TABLE llm.course_function_model_config
  DROP CONSTRAINT course_function_model_config_function_check;
ALTER TABLE llm.course_function_model_config
  ADD CONSTRAINT course_function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator',
    'embedding', 'practical_grader'));

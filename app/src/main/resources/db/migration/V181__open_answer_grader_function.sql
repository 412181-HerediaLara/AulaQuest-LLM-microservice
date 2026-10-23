-- Suma el corrector de preguntas abiertas como función con modelo propio, asignable global y por
-- curso, separada de EVALUATOR (registro 2026-10-23, decisión D6). Sin asignación, el corrector
-- sigue usando el modelo de evaluator, así que esta migración no cambia ningún comportamiento.
-- Parte de las listas de V178, que sumó authoring: se conservan todos sus valores.
-- No crea filas ni modifica datos existentes.
ALTER TABLE llm.function_model_config DROP CONSTRAINT function_model_config_function_check;
ALTER TABLE llm.function_model_config ADD CONSTRAINT function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'generator', 'embedding',
    'social_moderation', 'practical_grader', 'authoring', 'open_answer_grader'));

ALTER TABLE llm.course_function_model_config
  DROP CONSTRAINT course_function_model_config_function_check;
ALTER TABLE llm.course_function_model_config
  ADD CONSTRAINT course_function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'embedding', 'practical_grader',
    'authoring', 'open_answer_grader'));

-- Funciones EVALUATOR_B y EVALUATOR_ARBITER (equipo de evaluación: evaluador B y árbitro).
--
-- Solo amplía los CHECK de las asignaciones de modelo por función, global y por curso: no crea
-- filas, no modifica datos ni asigna modelo. Las dos funciones no tienen asignación por defecto
-- en la base; el modelo lo asigna una persona por configuración (defaults del stack en
-- llm.evaluation-team.*). Sus llamadas se registran con el dominio 'evaluator', que ya existe en
-- ai_call_log, así que esa tabla no cambia.
-- Listas tomadas de V297, que son las vigentes.
ALTER TABLE llm.function_model_config
  DROP CONSTRAINT function_model_config_function_check;
ALTER TABLE llm.function_model_config
  ADD CONSTRAINT function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'generator', 'embedding',
    'social_moderation', 'practical_grader', 'authoring', 'open_answer_grader', 'agent',
    'code_agent', 'calibration_copilot', 'evaluator_b', 'evaluator_arbiter'));

ALTER TABLE llm.course_function_model_config
  DROP CONSTRAINT course_function_model_config_function_check;
ALTER TABLE llm.course_function_model_config
  ADD CONSTRAINT course_function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'embedding', 'practical_grader',
    'authoring', 'open_answer_grader', 'generator', 'agent', 'code_agent',
    'calibration_copilot', 'evaluator_b', 'evaluator_arbiter'));

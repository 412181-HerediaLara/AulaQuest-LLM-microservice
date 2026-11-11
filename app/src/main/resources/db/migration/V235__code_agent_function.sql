-- Función CODE_AGENT (agente de código: niveles ASSISTED y AGENT de /assistant/steps).
--
-- CODE_AGENT no se siembra: sin fila el agente de código queda deshabilitado (no usa
-- los modelos del Tutor). Solo amplía los CHECK; no crea filas ni modifica datos.
ALTER TABLE llm.function_model_config
  DROP CONSTRAINT function_model_config_function_check;
ALTER TABLE llm.function_model_config
  ADD CONSTRAINT function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'generator', 'embedding',
    'social_moderation', 'practical_grader', 'authoring', 'open_answer_grader', 'agent',
    'code_agent'));

ALTER TABLE llm.course_function_model_config
  DROP CONSTRAINT course_function_model_config_function_check;
ALTER TABLE llm.course_function_model_config
  ADD CONSTRAINT course_function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'embedding', 'practical_grader',
    'authoring', 'open_answer_grader', 'generator', 'agent', 'code_agent'));

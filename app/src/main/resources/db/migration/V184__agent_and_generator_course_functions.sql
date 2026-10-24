-- Ampliación del AI Gateway (SDD 2026-10-24): el agente gana función propia y
-- el generador de teóricos se puede asignar por curso.
--
-- AGENT no se siembra: la ausencia de fila es la herencia del Tutor. GENERATOR
-- ya existe como función global; esta migración solo habilita su fila de curso.
-- Solo agrega valores a los CHECK; no crea filas ni modifica datos existentes.
ALTER TABLE llm.function_model_config
  DROP CONSTRAINT function_model_config_function_check;
ALTER TABLE llm.function_model_config
  ADD CONSTRAINT function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'generator', 'embedding',
    'social_moderation', 'practical_grader', 'authoring', 'open_answer_grader', 'agent'));

ALTER TABLE llm.course_function_model_config
  DROP CONSTRAINT course_function_model_config_function_check;
ALTER TABLE llm.course_function_model_config
  ADD CONSTRAINT course_function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'embedding', 'practical_grader',
    'authoring', 'open_answer_grader', 'generator', 'agent'));

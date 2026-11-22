-- Función CALIBRATION_COPILOT (copiloto de calibración del docente) y su dominio de consumo
-- 'calibration_copilot'.
--
-- Solo amplía los CHECK: no crea filas, no modifica datos ni asigna modelo. La función no tiene
-- asignación por defecto: el modelo lo asigna una persona después, por configuración.
-- Listas tomadas de V235 (función) y V225 (dominio de ai_call_log), que son las vigentes.
ALTER TABLE llm.function_model_config
  DROP CONSTRAINT function_model_config_function_check;
ALTER TABLE llm.function_model_config
  ADD CONSTRAINT function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'generator', 'embedding',
    'social_moderation', 'practical_grader', 'authoring', 'open_answer_grader', 'agent',
    'code_agent', 'calibration_copilot'));

ALTER TABLE llm.course_function_model_config
  DROP CONSTRAINT course_function_model_config_function_check;
ALTER TABLE llm.course_function_model_config
  ADD CONSTRAINT course_function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'embedding', 'practical_grader',
    'authoring', 'open_answer_grader', 'generator', 'agent', 'code_agent',
    'calibration_copilot'));

ALTER TABLE llm.ai_call_log DROP CONSTRAINT ai_call_log_domain_check;
ALTER TABLE llm.ai_call_log ADD CONSTRAINT ai_call_log_domain_check
  CHECK (domain IN ('tutor', 'agent', 'personalized_challenge', 'evaluator', 'rag',
    'moderation', 'generator', 'open_answer_grader', 'platform', 'unattributed',
    'practical_grader', 'authoring', 'assistant', 'calibration_copilot'));

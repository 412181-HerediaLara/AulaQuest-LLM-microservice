-- La moderación social del chat (SOCIAL_MODERATION) deja de tener sus modelos fijos en
-- llm.moderation.classifiers: se asigna como las demás funciones, con un principal que decide
-- y un respaldo (llm.function_model_backups). Solo global: un curso no la reemplaza, así que
-- llm.course_function_model_config no cambia. Sin fila rige la configuración de application.yml.
ALTER TABLE llm.function_model_config DROP CONSTRAINT function_model_config_function_check;
ALTER TABLE llm.function_model_config ADD CONSTRAINT function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'generator', 'embedding', 'social_moderation'));

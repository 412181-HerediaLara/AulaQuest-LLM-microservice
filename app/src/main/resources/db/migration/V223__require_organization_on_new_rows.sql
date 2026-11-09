-- Punto 8 del PR 3: toda fila nueva trae organización. NOT VALID exige la regla en INSERT y
-- UPDATE sin revisar el historial (filas de cursos que nunca se registraron pueden tener NULL);
-- se valida con VALIDATE CONSTRAINT cuando ese historial se limpie.
-- Quedan fuera: el catálogo (NULL = contenido de la plataforma), provider_credentials (ya tiene su
-- propio CHECK) y las tablas donde una fila sin organización es válida hoy: consumo, auditoría y
-- eventos de plataforma, deployments y calibraciones PLATFORM, moderación fuera de un pedido y
-- help_manuals (ya tiene su CHECK por alcance: PLATFORM sin organización), evaluation_presets (las plantillas PUBLIC no tienen curso: su alcance entre organizaciones
-- queda como pregunta abierta).
DO $$
DECLARE
  t text;
BEGIN
  FOR t IN
    SELECT c.table_name
      FROM information_schema.columns c
      JOIN information_schema.tables tb
        ON tb.table_schema = c.table_schema AND tb.table_name = c.table_name AND tb.table_type = 'BASE TABLE'
     WHERE c.table_schema = 'llm' AND c.column_name = 'organization_id' AND c.is_nullable = 'YES'
       AND c.table_name NOT IN ('rubric_families', 'evaluator_skills', 'evaluator_skill_catalog_courses',
                                'evaluator_skill_catalog_tags', 'evaluator_skill_attachments',
                                'provider_credentials', 'ai_call_log', 'audit_events', 'event_outbox',
                                'model_deployments', 'calibration_runs', 'calibration_policies',
                                'moderation_decisions', 'moderation_remoderation_queue',
                                'evaluator_skill_clone_audits', 'evaluator_skill_usage_history',
                                'evaluator_availability_snapshots', 'evaluation_profile_snapshots',
                                'calibration_verification_windows', 'evaluation_presets', 'help_manuals')
  LOOP
    EXECUTE format(
      'ALTER TABLE llm.%I ADD CONSTRAINT %I CHECK (organization_id IS NOT NULL) NOT VALID',
      t, t || '_organization_required');
  END LOOP;
END $$;

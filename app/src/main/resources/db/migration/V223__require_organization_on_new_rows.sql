-- Punto 8 del PR 3: toda fila nueva trae organización.
-- Se exige con un trigger y no con un CHECK ... NOT VALID: Postgres evalúa un CHECK NOT VALID en cada
-- UPDATE, así que una fila vieja con organización NULL (de un curso que nunca se registró) dejaría de
-- poder actualizarse, por ejemplo al purgar un incidente de moderación. El trigger solo actúa en un
-- INSERT o cuando un UPDATE cambia organization_id: las filas viejas siguen actualizándose y no hay
-- constraint que validar después.
-- Corre después de fill_organization_id (V196), que completa la columna desde el curso: por eso se
-- llama zz_*, ya que los triggers BEFORE se ejecutan por orden alfabético.
-- Quedan fuera: el catálogo (NULL = contenido de la plataforma), provider_credentials (ya tiene su
-- propio CHECK) y las tablas donde una fila sin organización es válida hoy: consumo, auditoría y
-- eventos de plataforma, deployments y calibraciones PLATFORM, moderación fuera de un pedido (incidentes sin curso incluidos) y
-- help_manuals (ya tiene su CHECK por alcance: PLATFORM sin organización), evaluation_presets (las plantillas PUBLIC no tienen curso: su alcance entre organizaciones
-- queda como pregunta abierta).
CREATE FUNCTION llm.require_organization_id() RETURNS trigger AS $$
BEGIN
  IF NEW.organization_id IS NULL
      AND (TG_OP = 'INSERT' OR NEW.organization_id IS DISTINCT FROM OLD.organization_id) THEN
    RAISE EXCEPTION 'organization_id es obligatorio en %.%', TG_TABLE_SCHEMA, TG_TABLE_NAME
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$ LANGUAGE plpgsql;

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
                                'moderation_incidents', 'moderation_decisions', 'moderation_remoderation_queue',
                                'evaluator_skill_clone_audits', 'evaluator_skill_usage_history',
                                'evaluator_availability_snapshots', 'evaluation_profile_snapshots',
                                'calibration_verification_windows', 'evaluation_presets', 'help_manuals')
  LOOP
    EXECUTE format(
      'CREATE TRIGGER zz_require_organization_id BEFORE INSERT OR UPDATE OF organization_id ON llm.%I'
      || ' FOR EACH ROW EXECUTE FUNCTION llm.require_organization_id()', t);
  END LOOP;
END $$;

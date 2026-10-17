-- Los Golden Sets de packs modulares usan claves de dimensión definidas por el
-- docente. Se conservan objetos JSON no vacíos y puntajes enteros 0..100.
-- Las validaciones de claves requeridas siguen en la capa de aplicación, donde
-- se conoce la versión de rúbrica seleccionada.
CREATE OR REPLACE FUNCTION llm.valid_reference_scores(value JSONB) RETURNS BOOLEAN
LANGUAGE sql IMMUTABLE AS $$
  SELECT CASE
    WHEN jsonb_typeof(value) IS DISTINCT FROM 'object' OR value = '{}'::jsonb THEN FALSE
    ELSE NOT EXISTS (
      SELECT 1
      FROM jsonb_each(value) AS score(key, item)
      WHERE jsonb_typeof(item) <> 'number'
         OR (item #>> '{}') !~ '^(0|[1-9][0-9]?|100)$'
    )
  END;
$$;

-- El retiro de un pack es lógico: sus versiones y resultados continúan
-- disponibles para auditoría y reproducción, pero dejan de ser seleccionables.
ALTER TABLE llm.rubric_families
  ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS deleted_by_user_id UUID;

DROP INDEX IF EXISTS llm.rubric_families_course_name_unique;
CREATE UNIQUE INDEX IF NOT EXISTS rubric_families_course_name_active_unique
  ON llm.rubric_families (course_id, name)
  WHERE scope = 'COURSE' AND deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS rubric_families_active_course_idx
  ON llm.rubric_families (course_id, created_at DESC)
  WHERE scope = 'COURSE' AND deleted_at IS NULL;

-- La inmutabilidad de rubric_version_v2 no protege sus filas hijas. Impedir
-- cambios directos a las dimensiones de un pack de CURSO ya publicado: es el
-- único alcance con ciclo de vida de borrador/publicación de este plan. Las
-- rúbricas modulares de alcance PLATFORM (overlays de desafío, presets, etc.)
-- tienen su propio ciclo de vida y no pasan por este borrador, así que quedan
-- fuera de esta restricción.
CREATE OR REPLACE FUNCTION llm.prevent_published_custom_rubric_dimension_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  target_state TEXT;
  target_scope TEXT;
BEGIN
  IF TG_OP <> 'INSERT' THEN
    SELECT v.state::text, f.scope::text INTO target_state, target_scope
    FROM llm.rubric_version_v2 v JOIN llm.rubric_families f ON f.id = v.family_id
    WHERE v.id = OLD.rubric_version_id;
    IF target_scope = 'COURSE' AND target_state IN ('PUBLISHED', 'SUPERSEDED') THEN
      RAISE EXCEPTION 'published rubric dimensions cannot be changed (version_id=%)', OLD.rubric_version_id
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF TG_OP <> 'DELETE' THEN
    SELECT v.state::text, f.scope::text INTO target_state, target_scope
    FROM llm.rubric_version_v2 v JOIN llm.rubric_families f ON f.id = v.family_id
    WHERE v.id = NEW.rubric_version_id;
    IF target_scope = 'COURSE' AND target_state IN ('PUBLISHED', 'SUPERSEDED') THEN
      RAISE EXCEPTION 'published rubric dimensions cannot be changed (version_id=%)', NEW.rubric_version_id
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF TG_OP = 'DELETE' THEN
    RETURN OLD;
  END IF;
  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS rubric_custom_dimensions_immutable ON llm.rubric_custom_dimensions;
CREATE TRIGGER rubric_custom_dimensions_immutable
  BEFORE INSERT OR UPDATE OR DELETE ON llm.rubric_custom_dimensions
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_published_custom_rubric_dimension_mutation();

-- V294: un solo sistema de skills. El versionado (artefactos, versiones y adjuntos) pasa a
-- ser la única fuente. Se migran los metadatos del catálogo legacy y las filas
-- course_evaluator_skills a adjuntos versionados, y después se eliminan las tablas legacy.
--
-- Regla de adjuntos (la misma que usa el PUT del curso desde esta versión):
--   * fila legacy activa  -> adjunto de curso (challenge_id NULL) a la última versión AVAILABLE
--                            del artefacto, salvo que el curso ya tenga un adjunto activo de ese
--                            artefacto (se conserva el versionado ya fijado).
--   * fila legacy inactiva -> los adjuntos activos del artefacto en ese curso se desactivan.
--   * sin fila legacy: no se toca nada (ya era versionado nativo).
-- enabled_by_default no se migra: V305 dejó de usarlo y solo rigen las filas explícitas.

-- 1. Metadatos del catálogo sobre el artefacto (antes vivían en llm.evaluator_skills).
ALTER TABLE llm.evaluator_skill_artifacts
  ADD COLUMN name VARCHAR(120),
  ADD COLUMN description TEXT,
  ADD COLUMN tool_type VARCHAR(32),
  ADD COLUMN visibility VARCHAR(16) NOT NULL DEFAULT 'PUBLIC'
    CHECK (visibility IN ('PUBLIC', 'PRIVATE')),
  ADD COLUMN author_id UUID,
  ADD COLUMN organization_id UUID,
  ADD COLUMN is_audit_flagged BOOLEAN NOT NULL DEFAULT false,
  ADD COLUMN cloned_from_skill_key VARCHAR(64),
  ADD COLUMN cloned_from_version INT,
  ADD COLUMN execution_order INT NOT NULL DEFAULT 0 CHECK (execution_order >= 0);

-- Filas legacy sin artefacto (no deberían existir después de V100): se crean con su versión 1,
-- para no perder sus adjuntos al eliminar la tabla.
INSERT INTO llm.evaluator_skill_artifacts
    (skill_key, artifact_type, name, description, tool_type, visibility, author_id,
     organization_id, is_audit_flagged, cloned_from_skill_key, cloned_from_version, execution_order)
SELECT s.skill_key, 'MARKDOWN', s.name, s.description, s.tool_type, s.visibility, s.author_id,
       s.organization_id, s.is_audit_flagged, s.cloned_from_skill_key, s.cloned_from_version,
       s.execution_order
FROM llm.evaluator_skills s
WHERE NOT EXISTS (SELECT 1 FROM llm.evaluator_skill_artifacts a WHERE a.skill_key = s.skill_key);

INSERT INTO llm.evaluator_skill_versions
    (artifact_id, version_number, content_markdown, content_hash, state, created_by_user_id,
     published_at)
SELECT a.artifact_id,
       GREATEST(s.version, 1),
       s.system_instruction,
       CASE WHEN s.content_hash ~ '^[0-9a-f]{64}$'
            THEN s.content_hash
            ELSE encode(digest(convert_to(s.system_instruction, 'UTF8'), 'sha256'), 'hex')
       END,
       CASE WHEN s.state IN ('AVAILABLE', 'UNDER_REVIEW', 'ARCHIVED', 'SUSPENDED',
                             'DISABLED', 'SECURITY_FAILED') THEN s.state
            ELSE 'AVAILABLE' END,
       s.author_id,
       s.published_at
FROM llm.evaluator_skills s
JOIN llm.evaluator_skill_artifacts a ON a.skill_key = s.skill_key
WHERE NOT EXISTS (SELECT 1 FROM llm.evaluator_skill_versions v WHERE v.artifact_id = a.artifact_id);

UPDATE llm.evaluator_skill_artifacts a
   SET name = s.name,
       description = s.description,
       tool_type = s.tool_type,
       visibility = s.visibility,
       author_id = s.author_id,
       organization_id = s.organization_id,
       is_audit_flagged = s.is_audit_flagged,
       cloned_from_skill_key = s.cloned_from_skill_key,
       cloned_from_version = s.cloned_from_version,
       execution_order = s.execution_order
  FROM llm.evaluator_skills s
 WHERE s.skill_key = a.skill_key;

ALTER TABLE llm.evaluator_skill_artifacts
  ALTER COLUMN name SET NOT NULL,
  ALTER COLUMN description SET NOT NULL,
  ALTER COLUMN tool_type SET NOT NULL;

CREATE INDEX evaluator_skill_artifacts_organization_idx
  ON llm.evaluator_skill_artifacts (organization_id);

-- 2. Filas legacy activas: adjunto de curso a la última versión publicada del artefacto.
INSERT INTO llm.evaluator_skill_attachments
    (course_id, challenge_id, skill_version_id, is_active, execution_order, attached_at)
SELECT c.course_id, NULL, latest.skill_version_id, true, s.execution_order, now()
FROM llm.course_evaluator_skills c
JOIN llm.evaluator_skills s ON s.skill_key = c.skill_key
JOIN llm.evaluator_skill_artifacts a ON a.skill_key = c.skill_key
JOIN LATERAL (
  SELECT v.skill_version_id
  FROM llm.evaluator_skill_versions v
  WHERE v.artifact_id = a.artifact_id
  ORDER BY (v.state = 'AVAILABLE') DESC, v.version_number DESC, v.skill_version_id DESC
  LIMIT 1
) latest ON true
WHERE c.is_active = true
  AND NOT EXISTS (
    SELECT 1
    FROM llm.evaluator_skill_attachments att
    JOIN llm.evaluator_skill_versions v2 ON v2.skill_version_id = att.skill_version_id
    WHERE att.course_id = c.course_id
      AND att.challenge_id IS NULL
      AND att.is_active = true
      AND v2.artifact_id = a.artifact_id
  );

-- 3. Filas legacy inactivas: se desactivan los adjuntos activos del curso para ese artefacto.
UPDATE llm.evaluator_skill_attachments att
   SET is_active = false,
       detached_at = now()
  FROM llm.evaluator_skill_versions v,
       llm.evaluator_skill_artifacts a,
       llm.course_evaluator_skills c
 WHERE v.skill_version_id = att.skill_version_id
   AND a.artifact_id = v.artifact_id
   AND c.skill_key = a.skill_key
   AND c.course_id = att.course_id
   AND c.is_active = false
   AND att.challenge_id IS NULL
   AND att.is_active = true;

-- 4. Se quitan las claves foráneas que apuntan a las tablas legacy (artefactos, filas de curso,
--    favoritos y etiquetas legacy). Las versiones y favoritos versionados ya no dependen de ellas.
DO $$
DECLARE
  fk record;
BEGIN
  FOR fk IN
    SELECT conrelid::regclass AS table_name, conname
    FROM pg_constraint
    WHERE contype = 'f' AND confrelid = 'llm.evaluator_skills'::regclass
  LOOP
    EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', fk.table_name, fk.conname);
  END LOOP;
END $$;

-- 5. Eliminación de las tablas legacy. Sus datos ya quedaron en artefactos, versiones,
--    adjuntos, favoritos versionados y etiquetas versionadas (V100, V121 y los pasos de arriba).
DROP TABLE llm.course_evaluator_skills;
DROP TABLE llm.evaluator_skill_favorites;
DROP TABLE llm.evaluator_skill_tags;
DROP TABLE llm.evaluator_skills;

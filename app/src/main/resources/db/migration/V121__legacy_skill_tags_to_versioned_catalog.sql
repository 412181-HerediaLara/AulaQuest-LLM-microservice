INSERT INTO llm.evaluator_skill_catalog_tags
  (normalized_name, display_name, tag_type)
SELECT DISTINCT lower(trim(t.tag)), trim(t.tag), t.tag_type::llm.skill_tag_type
FROM llm.evaluator_skill_tags t
WHERE nullif(trim(t.tag), '') IS NOT NULL
ON CONFLICT (normalized_name) DO UPDATE
  SET tag_type = CASE
    WHEN llm.evaluator_skill_catalog_tags.tag_type = 'CENTRAL'::llm.skill_tag_type
      OR EXCLUDED.tag_type = 'CENTRAL'::llm.skill_tag_type
      THEN 'CENTRAL'::llm.skill_tag_type
    ELSE 'CUSTOM'::llm.skill_tag_type
  END;

WITH latest AS (
  SELECT DISTINCT ON (a.skill_key) a.skill_key, v.skill_version_id
  FROM llm.evaluator_skill_artifacts a
  JOIN llm.evaluator_skill_versions v ON v.artifact_id = a.artifact_id
  ORDER BY a.skill_key, v.version_number DESC, v.skill_version_id DESC
)
INSERT INTO llm.evaluator_skill_version_tags (skill_version_id, tag_id)
SELECT latest.skill_version_id, catalog_tag.tag_id
FROM llm.evaluator_skill_tags legacy_tag
JOIN latest ON latest.skill_key = legacy_tag.skill_key
JOIN llm.evaluator_skill_catalog_tags catalog_tag
  ON catalog_tag.normalized_name = lower(trim(legacy_tag.tag))
WHERE nullif(trim(legacy_tag.tag), '') IS NOT NULL
ON CONFLICT (skill_version_id, tag_id) DO NOTHING;

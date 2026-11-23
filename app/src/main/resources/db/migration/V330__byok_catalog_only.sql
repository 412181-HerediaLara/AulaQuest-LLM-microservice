-- BYOK sale solo de su catálogo (llm.byok_provider + Codex): los modelos que hoy salen de las
-- credenciales de la organización dejan de contar. Lo que está en uso (marcado por el ADMIN o
-- fijado por un curso) se muda al catálogo; el resto de las marcas y fijados queda inerte y se borra.
--
-- Atajo documentado: el id de proveedor replica ByokProviderId.of salvo el hash de los hosts largos.
-- Un slug de más de 32 caracteres (o una URL ilegible / no https) no se muda: se borra su marca o
-- fijado y se emite un NOTICE con organización, credencial y modelo para que una persona lo cargue
-- a mano en el catálogo.
-- No toca provider_credentials, los deployments de credencial ni assistant_turn_credential.

-- 1. Gemini y Anthropic nativos pueden vivir en el catálogo.
ALTER TABLE llm.model_deployments DROP CONSTRAINT model_deployments_byok_catalog_chk;
ALTER TABLE llm.model_deployments ADD CONSTRAINT model_deployments_byok_catalog_chk CHECK (
  byok_provider_id IS NULL OR (credential_id IS NULL AND organization_id IS NOT NULL
    AND provider_key IN ('openai-compatible', 'gemini', 'anthropic')));

-- Proveedores conocidos (application.yml llm.student-keys.catalog.known-providers + D2).
CREATE TEMP TABLE byok_mig_known (id, base_url) ON COMMIT DROP AS VALUES
  ('openai', 'https://api.openai.com/v1'), ('groq', 'https://api.groq.com/openai/v1'),
  ('openrouter', 'https://openrouter.ai/api/v1'), ('opencode', 'https://opencode.ai/inference'),
  ('deepseek', 'https://api.deepseek.com/v1'), ('mistral', 'https://api.mistral.ai/v1'),
  ('together', 'https://api.together.xyz/v1'), ('xai', 'https://api.x.ai/v1'),
  ('gemini', 'https://generativelanguage.googleapis.com'), ('anthropic', 'https://api.anthropic.com');

-- 2. Deployments de credencial en uso (marca o fijado), con el id de proveedor derivado.
CREATE TEMP TABLE byok_mig_src ON COMMIT DROP AS
WITH raw AS (
  SELECT d.id AS dep_id, c.id AS cred_id, c.organization_id AS org,
         CASE WHEN c.scope = 'COURSE' THEN c.course_cohort_id END AS course,
         d.provider_key, d.model_id,
         nullif(btrim(c.public_configuration ->> 'baseUrl'), '') AS url
    FROM llm.model_deployments d
    JOIN llm.provider_credentials c ON c.id = d.credential_id
   WHERE c.state = 'ACTIVE' AND c.scope IN ('GLOBAL', 'COURSE') AND c.organization_id IS NOT NULL
     AND d.provider_key IN ('openai-compatible', 'gemini', 'anthropic')
     AND (EXISTS (SELECT 1 FROM llm.byok_enabled_model m WHERE m.deployment_id = d.id)
          OR EXISTS (SELECT 1 FROM llm.course_student_key_model p WHERE p.deployment_id = d.id))
), parsed AS (
  SELECT raw.*, regexp_match(url, '^https?://([^/:?#@]+)(?::([0-9]{1,5}))?([/?#].*)?$', 'i') AS m FROM raw
), hosted AS (
  SELECT parsed.*, lower(m[1]) AS host,
         CASE WHEN m[2]::int > 0 AND m[2]::int <> 443 THEN m[2] END AS port
    FROM parsed
), slugged AS (
  SELECT hosted.*,
         CASE WHEN provider_key <> 'openai-compatible' THEN provider_key
              WHEN host = 'api.openai.com' THEN 'openai'
              ELSE regexp_replace(regexp_replace(host || coalesce('-' || port, ''), '[^a-z0-9]+', '-', 'g'),
                                  '^-+|-+$', '', 'g') END AS slug
    FROM hosted
)
SELECT dep_id, cred_id, org, course, provider_key, model_id, slug, host,
       CASE provider_key WHEN 'gemini' THEN 'https://generativelanguage.googleapis.com'
                         WHEN 'anthropic' THEN 'https://api.anthropic.com'
                         ELSE regexp_replace(url, '/+$', '') END AS base_url,
       CASE provider_key WHEN 'gemini' THEN 'Google Gemini'
                         WHEN 'anthropic' THEN 'Anthropic'
                         ELSE CASE host WHEN 'api.openai.com' THEN 'OpenAI' WHEN 'api.groq.com' THEN 'Groq'
                                        WHEN 'api.deepseek.com' THEN 'DeepSeek' WHEN 'openrouter.ai' THEN 'OpenRouter'
                                        WHEN 'api.mistral.ai' THEN 'Mistral' WHEN 'api.together.xyz' THEN 'Together'
                                        WHEN 'api.x.ai' THEN 'xAI' ELSE left(host, 80) END END AS label,
       (provider_key <> 'openai-compatible'
        OR (m IS NOT NULL AND url ~* '^https://' AND length(url) <= 500
            AND slug ~ '^[a-z0-9-]{1,32}$' AND slug NOT IN ('gemini', 'anthropic', 'chatgpt-codex')
            AND (slug <> 'openai' OR host = 'api.openai.com'))) AS valid
  FROM slugged;

-- Lo que no se puede mudar queda a la vista de quien opere la base.
DO $$
DECLARE r RECORD;
BEGIN
  FOR r IN SELECT org, cred_id, model_id FROM byok_mig_src WHERE NOT valid ORDER BY org, cred_id, model_id LOOP
    RAISE NOTICE 'byok catalog-only: not migrated (unreadable or oversized provider id): organization=%, credential=%, model=%',
      r.org, r.cred_id, r.model_id;
  END LOOP;
END $$;

-- 3. Un proveedor por (organización, alcance, id). created_by: quien aceptó una marca, si no quien
-- editó la política de un curso que lo fija, si no el UUID nulo.
CREATE TEMP TABLE byok_mig_prov ON COMMIT DROP AS
SELECT s.org, s.course, s.slug, min(s.base_url) AS base_url, min(s.label) AS label,
       coalesce((array_agg(m.accepted_by ORDER BY m.accepted_at) FILTER (WHERE m.accepted_by IS NOT NULL))[1],
                (array_agg(pol.updated_by ORDER BY pol.updated_at) FILTER (WHERE pol.updated_by IS NOT NULL))[1],
                '00000000-0000-0000-0000-000000000000'::uuid) AS created_by,
       NULL::uuid AS id
  FROM byok_mig_src s
  LEFT JOIN llm.byok_enabled_model m ON m.deployment_id = s.dep_id
  LEFT JOIN llm.course_student_key_model p ON p.deployment_id = s.dep_id
  LEFT JOIN llm.course_student_key_policy pol
    ON pol.organization_id = p.organization_id AND pol.course_cohort_id = p.course_cohort_id
 WHERE s.valid
 GROUP BY s.org, s.course, s.slug;

INSERT INTO llm.byok_provider (organization_id, course_cohort_id, provider, label, base_url, known_id, created_by, created_at)
SELECT p.org, p.course, p.slug, p.label, p.base_url, k.id, p.created_by, now()
  FROM byok_mig_prov p
  LEFT JOIN byok_mig_known k ON k.base_url = p.base_url
 WHERE NOT EXISTS (SELECT 1 FROM llm.byok_provider b
                    WHERE b.organization_id = p.org AND b.course_cohort_id IS NOT DISTINCT FROM p.course
                      AND b.provider = p.slug AND b.removed_at IS NULL);

UPDATE byok_mig_prov p SET id = b.id
  FROM llm.byok_provider b
 WHERE b.organization_id = p.org AND b.course_cohort_id IS NOT DISTINCT FROM p.course
   AND b.provider = p.slug AND b.removed_at IS NULL;

-- 4. Un deployment por (proveedor, modelo): se reusa el de catálogo si ya existe.
CREATE TEMP TABLE byok_mig_target ON COMMIT DROP AS
SELECT g.org, g.course, g.slug, g.model_id, g.prov_id,
       coalesce(e.id, gen_random_uuid()) AS dep_id, e.id IS NULL AS is_new
  FROM (SELECT DISTINCT s.org, s.course, s.slug, s.model_id, p.id AS prov_id
          FROM byok_mig_src s
          JOIN byok_mig_prov p ON p.org = s.org AND p.course IS NOT DISTINCT FROM s.course AND p.slug = s.slug
         WHERE s.valid) g
  LEFT JOIN LATERAL (SELECT d.id FROM llm.model_deployments d
                      WHERE d.byok_provider_id = g.prov_id AND d.credential_id IS NULL AND d.model_id = g.model_id
                        AND d.byok_course_cohort_id IS NOT DISTINCT FROM g.course
                      ORDER BY d.id LIMIT 1) e ON true;

INSERT INTO llm.model_deployments (id, provider_key, model_id, model_version, state, capabilities,
                                   organization_id, byok_provider_id, byok_course_cohort_id)
SELECT t.dep_id, CASE WHEN t.slug IN ('gemini', 'anthropic') THEN t.slug ELSE 'openai-compatible' END,
       t.model_id, t.model_id, 'ENABLED', '{"kind":"chat"}'::jsonb, t.org, t.prov_id, t.course
  FROM byok_mig_target t WHERE t.is_new;

CREATE TEMP TABLE byok_mig_map ON COMMIT DROP AS
SELECT s.dep_id AS old_dep, t.dep_id AS new_dep, t.org, t.course
  FROM byok_mig_src s
  JOIN byok_mig_target t ON t.org = s.org AND t.course IS NOT DISTINCT FROM s.course
                        AND t.slug = s.slug AND t.model_id = s.model_id
 WHERE s.valid;

-- 5. Una sola habilitación por modelo (V270: solo code_agent; V295: aceptación y retención).
CREATE TEMP TABLE byok_mig_marks ON COMMIT DROP AS
SELECT x.org, x.new_dep AS deployment_id,
       bool_or(x.accepted_for_assisted_levels) AS accepted,
       (array_agg(x.accepted_by ORDER BY x.accepted_at) FILTER (WHERE x.accepted_for_assisted_levels))[1] AS accepted_by,
       min(x.accepted_at) FILTER (WHERE x.accepted_for_assisted_levels) AS accepted_at,
       coalesce((array_agg(x.probe_mode ORDER BY x.accepted_at) FILTER (WHERE x.accepted_for_assisted_levels))[1],
                'MODELS') AS probe_mode,
       coalesce((array_agg(x.retention_class ORDER BY x.updated_at)
                   FILTER (WHERE x.retention_class IS NOT NULL AND x.retention_class <> 'UNKNOWN'))[1],
                (array_agg(x.retention_class) FILTER (WHERE x.retention_class = 'UNKNOWN'))[1]) AS retention_class,
       (array_agg(x.updated_by ORDER BY x.updated_at DESC))[1] AS updated_by,
       max(x.updated_at) AS updated_at
  FROM (SELECT mp.org, mp.new_dep, m.* FROM byok_mig_map mp
          JOIN llm.byok_enabled_model m ON m.deployment_id = mp.old_dep
        UNION ALL
        SELECT t.org, t.dep_id, m.* FROM byok_mig_target t
          JOIN llm.byok_enabled_model m ON m.deployment_id = t.dep_id) x
 GROUP BY x.org, x.new_dep;

DELETE FROM llm.byok_enabled_model WHERE deployment_id IN (SELECT deployment_id FROM byok_mig_marks);
INSERT INTO llm.byok_enabled_model (organization_id, deployment_id, tutor_enabled, code_agent_enabled, updated_by,
                                    updated_at, retention_class, accepted_for_assisted_levels, accepted_by,
                                    accepted_at, probe_mode)
SELECT org, deployment_id, false, true, updated_by, updated_at, retention_class, accepted, accepted_by,
       accepted_at, probe_mode
  FROM byok_mig_marks;

-- 6. Fijados de curso: repuntar, colapsar duplicados (menor position) y renumerar sin huecos.
CREATE TEMP TABLE byok_mig_touched ON COMMIT DROP AS
SELECT DISTINCT p.organization_id, p.course_cohort_id, p.provider, p.function
  FROM llm.course_student_key_model p
  JOIN llm.model_deployments d ON d.id = p.deployment_id
 WHERE d.credential_id IS NOT NULL;

CREATE TEMP TABLE byok_mig_pin_candidates ON COMMIT DROP AS
SELECT p.organization_id, p.course_cohort_id, p.provider, p.function, p.model_id,
       p.deployment_id AS orig_dep, mp.new_dep, p.position
  FROM llm.course_student_key_model p
  JOIN byok_mig_map mp ON mp.old_dep = p.deployment_id
UNION ALL
SELECT p.organization_id, p.course_cohort_id, p.provider, p.function, p.model_id,
       p.deployment_id, p.deployment_id, p.position
  FROM llm.course_student_key_model p
 WHERE EXISTS (SELECT 1 FROM llm.course_student_key_model q JOIN byok_mig_map mp ON mp.old_dep = q.deployment_id
                WHERE q.organization_id = p.organization_id AND q.course_cohort_id = p.course_cohort_id
                  AND q.provider = p.provider AND q.function = p.function AND mp.new_dep = p.deployment_id);

DELETE FROM llm.course_student_key_model p USING byok_mig_pin_candidates c
 WHERE p.organization_id = c.organization_id AND p.course_cohort_id = c.course_cohort_id
   AND p.provider = c.provider AND p.function = c.function AND p.deployment_id = c.orig_dep;

INSERT INTO llm.course_student_key_model (organization_id, course_cohort_id, provider, model_id, deployment_id,
                                          position, function)
SELECT organization_id, course_cohort_id, provider, model_id, new_dep, position, function
  FROM (SELECT c.*, row_number() OVER (PARTITION BY organization_id, course_cohort_id, provider, function, new_dep
                                       ORDER BY position) AS rn
          FROM byok_mig_pin_candidates c) ranked
 WHERE rn = 1;

-- Lo que sigue apuntando a un deployment de credencial ya no tiene efecto.
DELETE FROM llm.course_student_key_model
 WHERE deployment_id IN (SELECT id FROM llm.model_deployments WHERE credential_id IS NOT NULL);
DELETE FROM llm.byok_enabled_model
 WHERE deployment_id IN (SELECT id FROM llm.model_deployments WHERE credential_id IS NOT NULL);

-- Renumeración en dos fases: el índice único de position no admite el cruce en un solo UPDATE.
CREATE TEMP TABLE byok_mig_renumber ON COMMIT DROP AS
SELECT p.organization_id, p.course_cohort_id, p.provider, p.function, p.deployment_id,
       min(p.position) OVER w + row_number() OVER (w ORDER BY p.position) - 1 AS new_position
  FROM llm.course_student_key_model p
  JOIN byok_mig_touched t ON t.organization_id = p.organization_id AND t.course_cohort_id = p.course_cohort_id
                         AND t.provider = p.provider AND t.function = p.function
WINDOW w AS (PARTITION BY p.organization_id, p.course_cohort_id, p.provider, p.function);

UPDATE llm.course_student_key_model p SET position = p.position + 10000
  FROM byok_mig_renumber r
 WHERE p.organization_id = r.organization_id AND p.course_cohort_id = r.course_cohort_id
   AND p.provider = r.provider AND p.function = r.function AND p.deployment_id = r.deployment_id;
UPDATE llm.course_student_key_model p SET position = r.new_position
  FROM byok_mig_renumber r
 WHERE p.organization_id = r.organization_id AND p.course_cohort_id = r.course_cohort_id
   AND p.provider = r.provider AND p.function = r.function AND p.deployment_id = r.deployment_id;

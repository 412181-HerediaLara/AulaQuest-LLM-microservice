-- BYOK sale solo de su catálogo (llm.byok_provider + Codex): los modelos que hoy salen de las
-- credenciales de la organización dejan de contar. Lo que está en uso (marcado por el ADMIN o
-- fijado por un curso) se muda al catálogo; el resto de las marcas y fijados queda inerte y se borra.
--
-- Atajo documentado: el id de proveedor replica ByokProviderId.of salvo el hash de los hosts largos.
-- No se muda (se borra su marca o fijado) un slug de más de 32 caracteres, una URL ilegible / no
-- https, ni un proveedor que el ADMIN o el curso sacó del catálogo (solo hay filas con removed_at).
-- Cada caso queda en llm.byok_catalog_only_skipped (y en un NOTICE) para que una persona lo cargue a
-- mano en el catálogo si corresponde.
-- D4: un modelo que la organización ya tiene (de una credencial GLOBAL o en su catálogo) no se copia a
-- un curso; los fijados del curso pasan al de la organización.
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
            AND (slug <> 'openai' OR host = 'api.openai.com'))) AS valid,
       CAST(NULL AS VARCHAR(40)) AS skip_reason
  FROM slugged;

UPDATE byok_mig_src SET skip_reason = 'UNREADABLE_PROVIDER_ID' WHERE NOT valid;

-- D4: si la organización ya tiene el modelo en ese proveedor (por una credencial GLOBAL en uso o en su
-- catálogo), el de una credencial de curso va a la organización en vez de crear una copia del curso.
UPDATE byok_mig_src s SET course = NULL
 WHERE s.valid AND s.course IS NOT NULL
   AND (EXISTS (SELECT 1 FROM byok_mig_src g
                 WHERE g.valid AND g.org = s.org AND g.course IS NULL AND g.slug = s.slug AND g.model_id = s.model_id)
        OR EXISTS (SELECT 1 FROM llm.model_deployments d
                     JOIN llm.byok_provider b ON b.id = d.byok_provider_id AND b.removed_at IS NULL
                    WHERE d.organization_id = s.org AND d.byok_course_cohort_id IS NULL AND b.course_cohort_id IS NULL
                      AND b.provider = s.slug AND d.model_id = s.model_id AND d.state = 'ENABLED'
                      AND d.credential_id IS NULL));

-- Un proveedor que alguien sacó del catálogo no se vuelve a crear: solo hay filas dadas de baja.
UPDATE byok_mig_src s SET valid = false, skip_reason = 'PROVIDER_REMOVED'
 WHERE s.valid
   AND NOT EXISTS (SELECT 1 FROM llm.byok_provider b
                    WHERE b.organization_id = s.org AND b.course_cohort_id IS NOT DISTINCT FROM s.course
                      AND b.provider = s.slug AND b.removed_at IS NULL)
   AND EXISTS (SELECT 1 FROM llm.byok_provider b
                WHERE b.organization_id = s.org AND b.course_cohort_id IS NOT DISTINCT FROM s.course
                  AND b.provider = s.slug AND b.removed_at IS NOT NULL);

-- Lo que no se muda queda registrado: una fila por deployment y por curso que lo tenía fijado.
CREATE TABLE llm.byok_catalog_only_skipped (
  organization_id UUID NOT NULL,
  credential_id UUID NOT NULL,
  deployment_id UUID NOT NULL,
  provider TEXT,
  model_id TEXT NOT NULL,
  pinned_course_cohort_id UUID,
  had_admin_mark BOOLEAN NOT NULL,
  reason VARCHAR(40) NOT NULL,
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT now());

COMMENT ON TABLE llm.byok_catalog_only_skipped IS
  'V333 (ADR-037): marcas y fijados de modelos de credenciales que no se mudaron al catálogo BYOK.';

INSERT INTO llm.byok_catalog_only_skipped (organization_id, credential_id, deployment_id, provider, model_id,
                                           pinned_course_cohort_id, had_admin_mark, reason)
SELECT DISTINCT s.org, s.cred_id, s.dep_id, s.slug, s.model_id, p.course_cohort_id,
       EXISTS (SELECT 1 FROM llm.byok_enabled_model m WHERE m.deployment_id = s.dep_id), s.skip_reason
  FROM byok_mig_src s
  LEFT JOIN llm.course_student_key_model p ON p.deployment_id = s.dep_id
 WHERE NOT s.valid;

-- Y a la vista de quien opere la base.
DO $$
DECLARE r RECORD;
BEGIN
  FOR r IN SELECT org, cred_id, model_id, skip_reason FROM byok_mig_src WHERE NOT valid
            ORDER BY org, cred_id, model_id LOOP
    RAISE NOTICE 'byok catalog-only: not migrated (%): organization=%, credential=%, model=%',
      r.skip_reason, r.org, r.cred_id, r.model_id;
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
-- La posición es del curso entero (CourseStudentKeyPolicyRepository.save numera 0..n-1 entre todos los
-- proveedores y funciones, y find ordena por ella): se renumera por curso, no por proveedor.
CREATE TEMP TABLE byok_mig_touched ON COMMIT DROP AS
SELECT DISTINCT p.organization_id, p.course_cohort_id
  FROM llm.course_student_key_model p
  JOIN llm.model_deployments d ON d.id = p.deployment_id
 WHERE d.credential_id IS NOT NULL;

-- 6b. D4 también para lo que ya estaba en el catálogo (ADR-036): una copia de curso de un modelo que la
-- organización tiene en el mismo proveedor (mismo id público) sale del catálogo y sus fijados pasan al de
-- la organización. La copia queda DISABLED, como hace removeCatalogModel cuando está referenciada.
CREATE TEMP TABLE byok_mig_course_copies ON COMMIT DROP AS
SELECT DISTINCT ON (c.id) c.id AS copy_dep, o.id AS org_dep
  FROM llm.model_deployments c
  JOIN llm.byok_provider cb ON cb.id = c.byok_provider_id AND cb.removed_at IS NULL
  JOIN llm.byok_provider ob ON ob.organization_id = c.organization_id AND ob.course_cohort_id IS NULL
                           AND ob.provider = cb.provider AND ob.removed_at IS NULL
  JOIN llm.model_deployments o ON o.byok_provider_id = ob.id AND o.byok_course_cohort_id IS NULL
                              AND o.model_id = c.model_id AND o.state = 'ENABLED' AND o.credential_id IS NULL
 WHERE c.byok_course_cohort_id IS NOT NULL AND c.state = 'ENABLED' AND c.credential_id IS NULL
 ORDER BY c.id, o.id;

INSERT INTO byok_mig_touched (organization_id, course_cohort_id)
SELECT DISTINCT p.organization_id, p.course_cohort_id
  FROM llm.course_student_key_model p
  JOIN byok_mig_course_copies cc ON cc.copy_dep = p.deployment_id
EXCEPT SELECT organization_id, course_cohort_id FROM byok_mig_touched;

-- Primero se agregan al mapa, así los fijados de las copias se repuntan y colapsan con los demás.
CREATE TEMP TABLE byok_mig_pin_map ON COMMIT DROP AS
SELECT old_dep, new_dep FROM byok_mig_map
UNION ALL
SELECT copy_dep, org_dep FROM byok_mig_course_copies;

CREATE TEMP TABLE byok_mig_pin_candidates ON COMMIT DROP AS
SELECT p.organization_id, p.course_cohort_id, p.provider, p.function, p.model_id,
       p.deployment_id AS orig_dep, mp.new_dep, p.position
  FROM llm.course_student_key_model p
  JOIN byok_mig_pin_map mp ON mp.old_dep = p.deployment_id
UNION ALL
SELECT p.organization_id, p.course_cohort_id, p.provider, p.function, p.model_id,
       p.deployment_id, p.deployment_id, p.position
  FROM llm.course_student_key_model p
 WHERE EXISTS (SELECT 1 FROM llm.course_student_key_model q JOIN byok_mig_pin_map mp ON mp.old_dep = q.deployment_id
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

-- Las copias de curso de 6b salen del catálogo; sus marcas ya no rigen.
DELETE FROM llm.byok_enabled_model WHERE deployment_id IN (SELECT copy_dep FROM byok_mig_course_copies);
UPDATE llm.model_deployments SET state = 'DISABLED'
 WHERE id IN (SELECT copy_dep FROM byok_mig_course_copies);

-- Renumeración en dos fases (el índice único de position no admite el cruce en un solo UPDATE),
-- 0..n-1 por curso y en el orden que ya tenían, como la escribe la política.
CREATE TEMP TABLE byok_mig_renumber ON COMMIT DROP AS
SELECT p.organization_id, p.course_cohort_id, p.provider, p.function, p.deployment_id,
       row_number() OVER (PARTITION BY p.organization_id, p.course_cohort_id
                          ORDER BY p.position, p.provider, p.function, p.deployment_id) - 1 AS new_position
  FROM llm.course_student_key_model p
  JOIN byok_mig_touched t ON t.organization_id = p.organization_id AND t.course_cohort_id = p.course_cohort_id;

UPDATE llm.course_student_key_model p SET position = p.position + 10000
  FROM byok_mig_renumber r
 WHERE p.organization_id = r.organization_id AND p.course_cohort_id = r.course_cohort_id
   AND p.provider = r.provider AND p.function = r.function AND p.deployment_id = r.deployment_id;
UPDATE llm.course_student_key_model p SET position = r.new_position
  FROM byok_mig_renumber r
 WHERE p.organization_id = r.organization_id AND p.course_cohort_id = r.course_cohort_id
   AND p.provider = r.provider AND p.function = r.function AND p.deployment_id = r.deployment_id;

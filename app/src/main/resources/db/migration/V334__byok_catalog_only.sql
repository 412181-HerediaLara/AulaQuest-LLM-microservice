-- BYOK sale solo de su catálogo (llm.byok_provider + Codex): los modelos que hoy salen de las
-- credenciales de la organización dejan de contar. Lo que está en uso (marcado por el ADMIN o
-- fijado por un curso) se muda al catálogo; el resto de las marcas y fijados queda inerte y se borra.
--
-- Atajo documentado: el id de proveedor replica ByokProviderId.of salvo el hash de los hosts largos.
-- No se muda (se borra su marca o fijado) un slug de más de 32 caracteres, una URL ilegible / no
-- https, un proveedor que el ADMIN o el curso sacó del catálogo (solo hay filas con removed_at,
-- evaluado en su alcance original) ni una URL base distinta de la que ya tiene ese id de proveedor.
-- Cada caso queda en llm.byok_catalog_only_skipped (y en un NOTICE) para que una persona lo cargue a
-- mano en el catálogo si corresponde.
-- D4: un modelo que la organización ya tiene (de una credencial GLOBAL que se muda o en su catálogo
-- vigente) no se copia a un curso: los fijados del curso pasan al de la organización, sin copiar la
-- marca del curso. Si eso le quitara el acceso al curso (el de la organización no es elegible para el
-- Agente de código, por marca o por retención, y el del curso sí), queda en el curso y se registra como
-- KEPT_IN_COURSE.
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

-- URL base como la deja el alta (ByokProviderRules.requireUrl): sin barras finales y, además, con
-- el esquema y el host en minúscula y sin el :443 por defecto. byok_provider_url_chk distingue
-- mayúsculas, así que un HTTPS:// sin normalizar abortaría el INSERT.
CREATE FUNCTION pg_temp.byok_mig_norm_url(raw TEXT) RETURNS TEXT LANGUAGE sql IMMUTABLE AS $f$
  SELECT CASE WHEN m IS NULL THEN NULL
              ELSE 'https://' || lower(m[1]) || coalesce(':' || nullif(m[2], '443'), '')
                   || regexp_replace(coalesce(m[3], ''), '/+$', '') END
    FROM (SELECT regexp_match(btrim(raw), '^https://([^/:?#@]+)(?::([0-9]{1,5}))?([/?#].*)?$', 'i') AS m) parts
$f$;

-- La cadena del alumno solo usa para el Agente de código un modelo cuya retención lo admite sin aceptación
-- o que el ADMIN aceptó (StudentKeyChain.retentionReason / ModelRetention.assistedAllowed). Sin retención
-- declarada la app la deriva del host, cosa que esta migración no replica: quien la llama decide en qué
-- sentido es conservador.
CREATE FUNCTION pg_temp.byok_mig_assisted(accepted BOOLEAN, retention TEXT) RETURNS BOOLEAN
  LANGUAGE sql IMMUTABLE AS $f$
  SELECT coalesce(accepted, false) OR retention IN ('FORCED_NO_STORE', 'NOT_VISIBLE_TO_OWNER')
$f$;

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
SELECT dep_id, cred_id, org, course, course AS orig_course, provider_key, model_id, slug, host,
       EXISTS (SELECT 1 FROM llm.byok_enabled_model e WHERE e.deployment_id = dep_id) AS marked,
       -- Si el curso podía usarlo hoy; ante una retención sin declarar se asume que sí (conservador).
       EXISTS (SELECT 1 FROM llm.byok_enabled_model e
                WHERE e.deployment_id = dep_id AND e.code_agent_enabled
                  AND (e.retention_class IS NULL
                       OR pg_temp.byok_mig_assisted(e.accepted_for_assisted_levels, e.retention_class)))
         AS has_access,
       false AS kept_in_course,
       CASE provider_key WHEN 'gemini' THEN 'https://generativelanguage.googleapis.com'
                         WHEN 'anthropic' THEN 'https://api.anthropic.com'
                         ELSE pg_temp.byok_mig_norm_url(url) END AS base_url,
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

-- 2a. Un proveedor que alguien sacó del catálogo no se vuelve a crear: solo hay filas dadas de baja.
-- Se evalúa en el alcance original, antes de cualquier promoción: la baja del proveedor de la
-- organización no arrastra al de un curso.
UPDATE byok_mig_src s SET valid = false, skip_reason = 'PROVIDER_REMOVED'
 WHERE s.valid
   AND NOT EXISTS (SELECT 1 FROM llm.byok_provider b
                    WHERE b.organization_id = s.org AND b.course_cohort_id IS NOT DISTINCT FROM s.course
                      AND b.provider = s.slug AND b.removed_at IS NULL)
   AND EXISTS (SELECT 1 FROM llm.byok_provider b
                WHERE b.organization_id = s.org AND b.course_cohort_id IS NOT DISTINCT FROM s.course
                  AND b.provider = s.slug AND b.removed_at IS NOT NULL);

-- 2b. Una URL base por id de proveedor en toda la organización, como exige el alta (B9): la de un
-- proveedor vigente con ese id o, si no hay, la más usada por las credenciales. Una credencial con
-- otra URL base no se muda: su fijado apuntaría a otro endpoint.
CREATE TEMP TABLE byok_mig_url ON COMMIT DROP AS
SELECT s.org, s.slug,
       coalesce((SELECT min(pg_temp.byok_mig_norm_url(b.base_url)) FROM llm.byok_provider b
                  WHERE b.organization_id = s.org AND b.provider = s.slug AND b.removed_at IS NULL),
                mode() WITHIN GROUP (ORDER BY s.base_url)) AS base_url
  FROM byok_mig_src s
 WHERE s.valid AND s.provider_key = 'openai-compatible'
 GROUP BY s.org, s.slug;

UPDATE byok_mig_src s SET valid = false, skip_reason = 'BASE_URL_CONFLICT'
  FROM byok_mig_url u
 WHERE s.valid AND s.provider_key = 'openai-compatible' AND u.org = s.org AND u.slug = s.slug
   AND s.base_url IS DISTINCT FROM u.base_url;

-- 2c. D4: un modelo que la organización tiene en ese proveedor (una credencial GLOBAL que se muda o su
-- catálogo vigente) no se copia a un curso. El de la credencial del curso pasa al de la organización
-- solo si así conserva el acceso: el de la organización va a quedar elegible para el Agente de código
-- (habilitado y con la retención admitida o aceptada), o el del curso no lo era. Copiar la marca o la
-- aceptación del curso a la organización lo habilitaría en todos los cursos, así que si no se puede,
-- queda en el curso (como antes) y se registra para que el ADMIN decida.
-- La elegibilidad se calcula sobre las MISMAS marcas que fusiona el paso 5 y con la MISMA selección:
-- las de las credenciales GLOBAL que se mudan más la del deployment del catálogo que el paso 4 reutiliza
-- (el vigente y no archivado de menor id), aceptado si alguna lo aceptó y con la retención declarada que
-- elige el paso 5: primero una que admita el uso, después por (updated_at, deployment_id). El desempate por deployment_id importa: un mismo guardado
-- deja el mismo updated_at en todas sus marcas, y con dos órdenes distintos 2c podía decidir con una
-- retención y el paso 5 guardar otra. Sin retención declarada no se cuenta como elegible (conservador:
-- el curso conserva su copia).
CREATE TEMP TABLE byok_mig_org_model ON COMMIT DROP AS
WITH org_catalog AS (
  SELECT DISTINCT ON (d.organization_id, b.provider, d.model_id)
         d.organization_id AS org, b.provider AS slug, d.model_id, d.id AS dep_id
    FROM llm.model_deployments d
    JOIN llm.byok_provider b ON b.id = d.byok_provider_id AND b.removed_at IS NULL AND b.course_cohort_id IS NULL
   WHERE d.byok_course_cohort_id IS NULL AND d.state = 'ENABLED' AND d.credential_id IS NULL
     AND d.candidate_archived_at IS NULL
   ORDER BY d.organization_id, b.provider, d.model_id, d.id
), models AS (
  SELECT g.org, g.slug, g.model_id FROM byok_mig_src g WHERE g.valid AND g.orig_course IS NULL
  UNION
  SELECT c.org, c.slug, c.model_id FROM org_catalog c
), marks AS (
  SELECT g.org, g.slug, g.model_id, e.deployment_id, e.accepted_for_assisted_levels AS accepted,
         e.retention_class, e.updated_at
    FROM byok_mig_src g
    JOIN llm.byok_enabled_model e ON e.deployment_id = g.dep_id
   WHERE g.valid AND g.orig_course IS NULL
  UNION ALL
  SELECT c.org, c.slug, c.model_id, e.deployment_id, e.accepted_for_assisted_levels, e.retention_class,
         e.updated_at
    FROM org_catalog c
    JOIN llm.byok_enabled_model e ON e.deployment_id = c.dep_id
)
SELECT m.org, m.slug, m.model_id,
       count(k.org) > 0
         AND pg_temp.byok_mig_assisted(bool_or(k.accepted),
               (array_agg(k.retention_class
                          ORDER BY pg_temp.byok_mig_assisted(false, k.retention_class) DESC, k.updated_at,
                                   k.deployment_id)
                  FILTER (WHERE k.retention_class IS NOT NULL AND k.retention_class <> 'UNKNOWN'))[1])
         AS eligible
  FROM models m
  LEFT JOIN marks k ON k.org = m.org AND k.slug = m.slug AND k.model_id = m.model_id
 GROUP BY m.org, m.slug, m.model_id;

-- Se decide por grupo (curso, proveedor, modelo): si alguna credencial del curso daba acceso, ninguna
-- del grupo se separa hacia la organización salvo que el de la organización sea elegible.
UPDATE byok_mig_src s SET course = NULL
 WHERE s.valid AND s.course IS NOT NULL
   AND EXISTS (SELECT 1 FROM byok_mig_org_model o
                WHERE o.org = s.org AND o.slug = s.slug AND o.model_id = s.model_id)
   AND (NOT EXISTS (SELECT 1 FROM byok_mig_src x
                     WHERE x.valid AND x.has_access AND x.org = s.org AND x.orig_course = s.orig_course
                       AND x.slug = s.slug AND x.model_id = s.model_id)
        OR EXISTS (SELECT 1 FROM byok_mig_org_model o
                    WHERE o.org = s.org AND o.slug = s.slug AND o.model_id = s.model_id AND o.eligible));

UPDATE byok_mig_src s SET kept_in_course = true
 WHERE s.valid AND s.course IS NOT NULL
   AND EXISTS (SELECT 1 FROM byok_mig_org_model o
                WHERE o.org = s.org AND o.slug = s.slug AND o.model_id = s.model_id);

-- Lo que no se muda, o queda en el curso junto a un modelo igual de la organización, queda registrado:
-- una fila por deployment y por curso que lo tenía fijado.
CREATE TABLE llm.byok_catalog_only_skipped (
  organization_id UUID NOT NULL,
  credential_id UUID,
  deployment_id UUID NOT NULL,
  provider TEXT,
  model_id TEXT NOT NULL,
  pinned_course_cohort_id UUID,
  had_admin_mark BOOLEAN NOT NULL,
  reason VARCHAR(40) NOT NULL,
  recorded_at TIMESTAMPTZ NOT NULL DEFAULT now());

COMMENT ON TABLE llm.byok_catalog_only_skipped IS
  'V334 (ADR-037): lo que no se mudó al catálogo BYOK (UNREADABLE_PROVIDER_ID, PROVIDER_REMOVED, '
  'BASE_URL_CONFLICT: se perdió su marca y su fijado) y lo que quedó en el curso junto a un modelo igual '
  'de la organización sin habilitar (KEPT_IN_COURSE: conserva su acceso; credential_id nulo si ya era '
  'del catálogo). Lo revisa el ADMIN.';

INSERT INTO llm.byok_catalog_only_skipped (organization_id, credential_id, deployment_id, provider, model_id,
                                           pinned_course_cohort_id, had_admin_mark, reason)
SELECT DISTINCT s.org, s.cred_id, s.dep_id, s.slug, s.model_id, p.course_cohort_id, s.marked,
       coalesce(s.skip_reason, 'KEPT_IN_COURSE')
  FROM byok_mig_src s
  LEFT JOIN llm.course_student_key_model p ON p.deployment_id = s.dep_id
 WHERE NOT s.valid OR s.kept_in_course;

-- Y a la vista de quien opere la base.
DO $$
DECLARE r RECORD;
BEGIN
  FOR r IN SELECT org, cred_id, model_id, coalesce(skip_reason, 'KEPT_IN_COURSE') AS reason FROM byok_mig_src
            WHERE NOT valid OR kept_in_course ORDER BY org, cred_id, model_id LOOP
    RAISE NOTICE 'byok catalog-only: % : organization=%, credential=%, model=%',
      r.reason, r.org, r.cred_id, r.model_id;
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

-- 4. Un deployment por (proveedor, modelo): se reusa el de catálogo si ya existe y sigue vigente (uno
-- DISABLED lo descarta la cadena del alumno, así que se crea otro).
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
                        AND d.state = 'ENABLED' AND d.candidate_archived_at IS NULL
                      ORDER BY d.id LIMIT 1) e ON true;

INSERT INTO llm.model_deployments (id, provider_key, model_id, model_version, state, capabilities,
                                   organization_id, byok_provider_id, byok_course_cohort_id)
SELECT t.dep_id, CASE WHEN t.slug IN ('gemini', 'anthropic') THEN t.slug ELSE 'openai-compatible' END,
       t.model_id, t.model_id, 'ENABLED', '{"kind":"chat"}'::jsonb, t.org, t.prov_id, t.course
  FROM byok_mig_target t WHERE t.is_new;

CREATE TEMP TABLE byok_mig_map ON COMMIT DROP AS
SELECT s.dep_id AS old_dep, t.dep_id AS new_dep, t.org, t.course,
       (s.orig_course IS NOT NULL AND s.course IS NULL) AS promoted
  FROM byok_mig_src s
  JOIN byok_mig_target t ON t.org = s.org AND t.course IS NOT DISTINCT FROM s.course
                        AND t.slug = s.slug AND t.model_id = s.model_id
 WHERE s.valid;

-- 5. Una sola habilitación por modelo (V270: solo code_agent; V295: aceptación y retención). La marca
-- de un modelo de curso que pasó a la organización no se copia: lo habilitaría en todos los cursos
-- (2c solo lo pasa cuando el de la organización ya es elegible o el del curso no lo era). Toda elección
-- desempata por deployment_id, igual que 2c: con marcas del mismo updated_at el resultado no depende del
-- orden en que las lea la base. La retención prefiere una que admita el Agente de código sin aceptación:
-- si alguna de las marcas fusionadas dejaba usar el modelo, la fusionada también (un curso con dos
-- credenciales del mismo modelo no pierde el acceso que le daba una de ellas). 2c elige igual.
CREATE TEMP TABLE byok_mig_marks ON COMMIT DROP AS
SELECT x.org, x.new_dep AS deployment_id,
       bool_or(x.accepted_for_assisted_levels) AS accepted,
       (array_agg(x.accepted_by ORDER BY x.accepted_at, x.deployment_id)
          FILTER (WHERE x.accepted_for_assisted_levels))[1] AS accepted_by,
       min(x.accepted_at) FILTER (WHERE x.accepted_for_assisted_levels) AS accepted_at,
       coalesce((array_agg(x.probe_mode ORDER BY x.accepted_at, x.deployment_id)
                   FILTER (WHERE x.accepted_for_assisted_levels))[1],
                'MODELS') AS probe_mode,
       coalesce((array_agg(x.retention_class
                           ORDER BY pg_temp.byok_mig_assisted(false, x.retention_class) DESC, x.updated_at,
                                    x.deployment_id)
                   FILTER (WHERE x.retention_class IS NOT NULL AND x.retention_class <> 'UNKNOWN'))[1],
                (array_agg(x.retention_class) FILTER (WHERE x.retention_class = 'UNKNOWN'))[1]) AS retention_class,
       (array_agg(x.updated_by ORDER BY x.updated_at DESC, x.deployment_id))[1] AS updated_by,
       max(x.updated_at) AS updated_at
  FROM (SELECT mp.org, mp.new_dep, m.* FROM byok_mig_map mp
          JOIN llm.byok_enabled_model m ON m.deployment_id = mp.old_dep
         WHERE NOT mp.promoted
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
-- la organización, si así conserva el acceso: el de la organización es elegible para el Agente de código
-- (habilitado y con la retención admitida o aceptada, ya fusionadas en el paso 5) o la copia no lo era.
-- La copia queda DISABLED, como hace removeCatalogModel cuando está referenciada. Si no, queda como está
-- y se registra (KEPT_IN_COURSE) para que el ADMIN decida; la aceptación del docente nunca pasa a la
-- organización. Mismo criterio conservador que 2c ante una retención sin declarar.
CREATE TEMP TABLE byok_mig_course_dups ON COMMIT DROP AS
SELECT DISTINCT ON (c.id) c.id AS copy_dep, o.id AS org_dep, c.organization_id AS org, cb.provider,
       c.model_id, c.byok_course_cohort_id AS course,
       EXISTS (SELECT 1 FROM llm.byok_enabled_model m WHERE m.deployment_id = c.id) AS copy_marked,
       EXISTS (SELECT 1 FROM llm.byok_enabled_model m
                WHERE m.deployment_id = c.id AND m.code_agent_enabled
                  AND (m.retention_class IS NULL
                       OR pg_temp.byok_mig_assisted(m.accepted_for_assisted_levels, m.retention_class)))
         AS copy_access,
       EXISTS (SELECT 1 FROM llm.byok_enabled_model m
                WHERE m.deployment_id = o.id AND m.code_agent_enabled
                  AND pg_temp.byok_mig_assisted(m.accepted_for_assisted_levels, m.retention_class))
         AS org_eligible
  FROM llm.model_deployments c
  JOIN llm.byok_provider cb ON cb.id = c.byok_provider_id AND cb.removed_at IS NULL
  JOIN llm.byok_provider ob ON ob.organization_id = c.organization_id AND ob.course_cohort_id IS NULL
                           AND ob.provider = cb.provider AND ob.removed_at IS NULL
  JOIN llm.model_deployments o ON o.byok_provider_id = ob.id AND o.byok_course_cohort_id IS NULL
                              AND o.model_id = c.model_id AND o.state = 'ENABLED' AND o.credential_id IS NULL
 WHERE c.byok_course_cohort_id IS NOT NULL AND c.state = 'ENABLED' AND c.credential_id IS NULL
   -- Un destino de esta migración ya lo decidió 2c (por grupo y con la marca que guarda el paso 5): si
   -- quedó en el curso es para conservar el acceso, y 6b no lo revisa.
   AND c.id NOT IN (SELECT new_dep FROM byok_mig_map)
 ORDER BY c.id, org_eligible DESC, o.id;

CREATE TEMP TABLE byok_mig_course_copies ON COMMIT DROP AS
SELECT copy_dep, org_dep FROM byok_mig_course_dups WHERE org_eligible OR NOT copy_access;

INSERT INTO llm.byok_catalog_only_skipped (organization_id, credential_id, deployment_id, provider, model_id,
                                           pinned_course_cohort_id, had_admin_mark, reason)
SELECT DISTINCT d.org, NULL::uuid, d.copy_dep, d.provider, d.model_id, p.course_cohort_id, d.copy_marked,
       'KEPT_IN_COURSE'
  FROM byok_mig_course_dups d
  LEFT JOIN llm.course_student_key_model p ON p.deployment_id = d.copy_dep
 WHERE NOT (d.org_eligible OR NOT d.copy_access)
   -- Las que salen de una credencial que quedó en el curso ya están registradas desde 2c.
   AND d.copy_dep NOT IN (SELECT new_dep FROM byok_mig_map);

INSERT INTO byok_mig_touched (organization_id, course_cohort_id)
SELECT DISTINCT p.organization_id, p.course_cohort_id
  FROM llm.course_student_key_model p
  JOIN byok_mig_course_copies cc ON cc.copy_dep = p.deployment_id
EXCEPT SELECT organization_id, course_cohort_id FROM byok_mig_touched;

-- Primero se agregan al mapa, así los fijados de las copias se repuntan y colapsan con los demás. El
-- mapa se resuelve de punta a punta: si el destino de un deployment de credencial es una copia de curso
-- que 6b saca del catálogo, el fijado va directo al de la organización y nunca queda en la copia
-- DISABLED.
CREATE TEMP TABLE byok_mig_pin_map ON COMMIT DROP AS
SELECT mp.old_dep, coalesce(cc.org_dep, mp.new_dep) AS new_dep
  FROM byok_mig_map mp
  LEFT JOIN byok_mig_course_copies cc ON cc.copy_dep = mp.new_dep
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

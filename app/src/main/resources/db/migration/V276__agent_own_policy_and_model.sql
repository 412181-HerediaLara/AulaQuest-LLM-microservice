-- El Agente del curso (@agente) deja de heredar del Tutor: política y modelo propios, como CODE_AGENT.
-- Solo agrega: nada se borra ni se pisa. Cada copia deja al agente exactamente como venía funcionando
-- (con el modo, el respaldo y el modelo del Tutor), para que el despliegue no cambie nada a la vista.
-- Una fila `agent` que ya existe no se toca, salvo completarle el modo que antes no podía tener.
-- Un curso sin registrar en llm.course_organizations es de la organización de los datos existentes (V218).

-- 1. Política de la organización: el agente pasa a tener modo propio.
ALTER TABLE llm.function_availability_policy
  DROP CONSTRAINT function_availability_policy_agent_mode_chk;

-- Las filas `agent` que ya había (solo respaldo y espera) toman el modo y el cambio programado del Tutor
-- de su organización, que es lo que regía; sin fila de Tutor, ORGANIZATION.
WITH completed AS (
  UPDATE llm.function_availability_policy a
     SET mode = coalesce(t.mode, 'ORGANIZATION'),
         pending_mode = t.pending_mode,
         pending_effective_at = t.pending_effective_at,
         pending_requested_by = t.pending_requested_by,
         pending_requested_at = t.pending_requested_at,
         version = a.version + 1,
         updated_at = now()
    FROM llm.function_availability_policy a0
    LEFT JOIN llm.function_availability_policy t
      ON t.organization_id = a0.organization_id AND t.function = 'tutor'
   WHERE a0.organization_id = a.organization_id AND a0.function = a.function
     AND a.function = 'agent' AND a.mode IS NULL
  RETURNING a.organization_id, a.mode, a.fallback_to_org, a.fallback_cap_usd, a.fallback_cap_period, a.ai_hold_hours
)
INSERT INTO llm.function_availability_policy_history
  (organization_id, function, action, previous_mode, new_mode, fallback_to_org, fallback_cap_usd,
   fallback_cap_period, ai_hold_hours, effective_at, actor, reason)
SELECT organization_id, 'agent', 'CHANGED', NULL, mode, fallback_to_org, fallback_cap_usd,
       fallback_cap_period, ai_hold_hours, now(), NULL,
       'Separación del agente del tutor (V276): toma el modo que heredaba del tutor'
  FROM completed;

ALTER TABLE llm.function_availability_policy
  ADD CONSTRAINT function_availability_policy_mode_required_chk CHECK (mode IS NOT NULL);

-- 2. Organizaciones con política de Tutor y sin fila `agent`: el agente recibe una copia.
WITH copied AS (
  INSERT INTO llm.function_availability_policy
    (organization_id, function, mode, fallback_to_org, fallback_cap_usd, fallback_cap_period, ai_hold_hours,
     pending_mode, pending_effective_at, pending_requested_by, pending_requested_at)
  SELECT t.organization_id, 'agent', t.mode, t.fallback_to_org, t.fallback_cap_usd, t.fallback_cap_period,
         t.ai_hold_hours, t.pending_mode, t.pending_effective_at, t.pending_requested_by, t.pending_requested_at
    FROM llm.function_availability_policy t
   WHERE t.function = 'tutor'
  ON CONFLICT (organization_id, function) DO NOTHING
  RETURNING organization_id, mode, fallback_to_org, fallback_cap_usd, fallback_cap_period, ai_hold_hours
)
INSERT INTO llm.function_availability_policy_history
  (organization_id, function, action, previous_mode, new_mode, fallback_to_org, fallback_cap_usd,
   fallback_cap_period, ai_hold_hours, effective_at, actor, reason)
SELECT organization_id, 'agent', 'CHANGED', NULL, mode, fallback_to_org, fallback_cap_usd,
       fallback_cap_period, ai_hold_hours, now(), NULL,
       'Separación del agente del tutor (V276): política copiada del tutor'
  FROM copied;

-- 3. Excepciones por curso: el agente admite las suyas y recibe copia de las activas del Tutor.
ALTER TABLE llm.course_function_policy
  DROP CONSTRAINT course_function_policy_function_chk;
ALTER TABLE llm.course_function_policy
  ADD CONSTRAINT course_function_policy_function_chk CHECK (function NOT LIKE 'social_moderation%');

WITH copied AS (
  INSERT INTO llm.course_function_policy
    (organization_id, course_cohort_id, function, mode, fallback_to_org, fallback_cap_usd, fallback_cap_period,
     ai_hold_hours, pending_mode, pending_effective_at, pending_requested_by, pending_requested_at,
     pending_removal)
  SELECT t.organization_id, t.course_cohort_id, 'agent', t.mode, t.fallback_to_org, t.fallback_cap_usd,
         t.fallback_cap_period, t.ai_hold_hours, t.pending_mode, t.pending_effective_at,
         t.pending_requested_by, t.pending_requested_at, t.pending_removal
    FROM llm.course_function_policy t
   WHERE t.function = 'tutor' AND t.active
  ON CONFLICT (organization_id, course_cohort_id, function) DO NOTHING
  RETURNING organization_id, course_cohort_id, mode, fallback_to_org, fallback_cap_usd, fallback_cap_period,
            ai_hold_hours
)
INSERT INTO llm.function_availability_policy_history
  (organization_id, function, action, previous_mode, new_mode, fallback_to_org, fallback_cap_usd,
   fallback_cap_period, ai_hold_hours, effective_at, actor, reason, course_cohort_id)
SELECT organization_id, 'agent', 'CHANGED', NULL, mode, fallback_to_org, fallback_cap_usd,
       fallback_cap_period, ai_hold_hours, now(), NULL,
       'Separación del agente del tutor (V276): excepción del curso copiada del tutor', course_cohort_id
  FROM copied;

-- 4. Modelo. El agente no admite respaldos: se copia solo el principal del Tutor.
-- Primero los cursos (mientras la fila global todavía dice si el agente heredaba): donde el agente
-- resolvía al Tutor (sin fila `agent` del curso y sin fila `agent` global habilitada) y el curso tiene
-- Tutor propio, el agente recibe esa fila.
INSERT INTO llm.course_function_model_config
  (organization_id, course_cohort_id, function, model_deployment_id, enabled, activation_state, updated_at,
   updated_by_user_id)
SELECT c.organization_id, c.course_cohort_id, 'agent', c.model_deployment_id, c.enabled, 'ACTIVE', now(), NULL
  FROM (SELECT t.course_cohort_id, t.model_deployment_id, t.enabled,
               coalesce(t.organization_id,
                        (SELECT o.organization_id FROM llm.course_organizations o
                          WHERE o.course_id = t.course_cohort_id),
                        '${existing_data_organization_id}'::uuid) AS organization_id
          FROM llm.course_function_model_config t
         WHERE t.function = 'tutor') c
 WHERE NOT EXISTS (
     SELECT 1 FROM llm.function_model_config g
      WHERE g.function = 'agent' AND g.enabled AND g.organization_id = c.organization_id)
ON CONFLICT (course_cohort_id, function) DO NOTHING;

-- Después la global: cada organización con Tutor y sin fila `agent` recibe la del Tutor.
INSERT INTO llm.function_model_config
  (organization_id, function, model_deployment_id, enabled, updated_at, updated_by_user_id)
SELECT t.organization_id, 'agent', t.model_deployment_id, t.enabled, now(), NULL
  FROM llm.function_model_config t
 WHERE t.function = 'tutor'
ON CONFLICT (organization_id, function) DO NOTHING;

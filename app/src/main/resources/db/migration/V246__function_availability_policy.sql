-- M2 del plan de modos por función (ADR-032): política de disponibilidad de cada función de IA por
-- organización, su historial, el ledger del tope de respaldo y la ruta de cada llamada.
-- Solo agregados: sin fila de política rige el default del dominio (ORGANIZATION con respaldo, salvo
-- GENERATOR), que es el comportamiento de hoy. Las tablas con organization_id NOT NULL no necesitan el
-- trigger zz_require_organization_id de V223.

-- Una fila por (organización, función). Las funciones de moderación social quedan fuera: son de toda
-- la plataforma y siguen siempre en ORGANIZATION (decisión 2). AGENT no tiene modo propio: hereda del TUTOR.
CREATE TABLE llm.function_availability_policy (
  organization_id UUID NOT NULL,
  function VARCHAR(32) NOT NULL,
  mode VARCHAR(24),
  fallback_to_org BOOLEAN NOT NULL DEFAULT true,
  fallback_cap_usd NUMERIC(12,4),
  fallback_cap_period VARCHAR(8),
  ai_hold_hours INTEGER,
  pending_mode VARCHAR(24),
  pending_effective_at TIMESTAMPTZ,
  pending_requested_by UUID,
  pending_requested_at TIMESTAMPTZ,
  version INTEGER NOT NULL DEFAULT 1,
  updated_by UUID,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT function_availability_policy_pkey PRIMARY KEY (organization_id, function),
  CONSTRAINT function_availability_policy_function_chk CHECK (function NOT LIKE 'social_moderation%'),
  CONSTRAINT function_availability_policy_mode_chk
    CHECK (mode IS NULL OR mode IN ('ORGANIZATION', 'TEACHER_KEY_ONLY', 'OFF')),
  CONSTRAINT function_availability_policy_agent_mode_chk
    CHECK ((function = 'agent' AND mode IS NULL AND pending_mode IS NULL)
        OR (function <> 'agent' AND mode IS NOT NULL)),
  CONSTRAINT function_availability_policy_cap_chk
    CHECK (fallback_cap_usd IS NULL OR (fallback_to_org AND fallback_cap_usd > 0 AND fallback_cap_period IS NOT NULL)),
  CONSTRAINT function_availability_policy_cap_period_chk
    CHECK (fallback_cap_period IS NULL
        OR (fallback_cap_usd IS NOT NULL AND fallback_cap_period IN ('MONTH', 'WEEK', 'COURSE'))),
  CONSTRAINT function_availability_policy_hold_chk CHECK (ai_hold_hours IS NULL OR ai_hold_hours > 0),
  CONSTRAINT function_availability_policy_pending_mode_chk
    CHECK (pending_mode IS NULL OR pending_mode IN ('ORGANIZATION', 'TEACHER_KEY_ONLY', 'OFF')),
  CONSTRAINT function_availability_policy_pending_all_or_none_chk
    CHECK ((pending_mode IS NULL) = (pending_effective_at IS NULL)
       AND (pending_mode IS NULL) = (pending_requested_by IS NULL)
       AND (pending_mode IS NULL) = (pending_requested_at IS NULL)),
  CONSTRAINT function_availability_policy_version_chk CHECK (version >= 1)
);

-- Backfill: una función apagada hoy en la configuración de la organización pasa a OFF. Las de
-- course_function_model_config no se tocan (un override de curso apagado sigue apagado). El agente no
-- tiene modo propio y la moderación social queda fuera. Nada más se inserta: sin fila rige el default.
INSERT INTO llm.function_availability_policy (organization_id, function, mode, fallback_to_org)
SELECT c.organization_id, c.function, 'OFF', c.function <> 'generator'
  FROM llm.function_model_config c
 WHERE NOT c.enabled
   AND c.function <> 'agent'
   AND c.function NOT LIKE 'social_moderation%';

COMMENT ON COLUMN llm.function_model_config.enabled IS
  'Deprecado como interruptor de la organización: lo reemplaza llm.function_availability_policy (M2, ADR-032). '
  'Solo se conserva como dato de la asignación.';

-- Historial solo de inserción de la política. El orden lo da seq, no la hora: varias acciones de una
-- misma transacción comparten now().
CREATE TABLE llm.function_availability_policy_history (
  seq BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  organization_id UUID NOT NULL,
  function VARCHAR(32) NOT NULL,
  action VARCHAR(16) NOT NULL,
  previous_mode VARCHAR(24),
  new_mode VARCHAR(24),
  fallback_to_org BOOLEAN NOT NULL,
  fallback_cap_usd NUMERIC(12,4),
  fallback_cap_period VARCHAR(8),
  ai_hold_hours INTEGER,
  effective_at TIMESTAMPTZ,
  actor UUID,
  reason VARCHAR(500) NOT NULL,
  at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT function_availability_policy_history_function_chk CHECK (function NOT LIKE 'social_moderation%'),
  CONSTRAINT function_availability_policy_history_action_chk
    CHECK (action IN ('CHANGED', 'SCHEDULED', 'APPLIED', 'CANCELLED')),
  CONSTRAINT function_availability_policy_history_modes_chk
    CHECK ((previous_mode IS NULL OR previous_mode IN ('ORGANIZATION', 'TEACHER_KEY_ONLY', 'OFF'))
       AND (new_mode IS NULL OR new_mode IN ('ORGANIZATION', 'TEACHER_KEY_ONLY', 'OFF'))),
  CONSTRAINT function_availability_policy_history_period_chk
    CHECK (fallback_cap_period IS NULL OR fallback_cap_period IN ('MONTH', 'WEEK', 'COURSE'))
);

CREATE INDEX function_availability_policy_history_function_idx
  ON llm.function_availability_policy_history (organization_id, function, seq);

CREATE TRIGGER function_availability_policy_history_append_only
  BEFORE UPDATE OR DELETE ON llm.function_availability_policy_history
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();

-- Ledger del tope de respaldo por curso y período (la reserva atómica y su liberación son de la fase 3).
CREATE TABLE llm.course_fallback_spend (
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  function VARCHAR(32) NOT NULL,
  period_key VARCHAR(16) NOT NULL,
  spent_usd NUMERIC(24,8) NOT NULL DEFAULT 0 CHECK (spent_usd >= 0),
  reserved_usd NUMERIC(24,8) NOT NULL DEFAULT 0 CHECK (reserved_usd >= 0),
  cap_usd NUMERIC(24,8) CHECK (cap_usd IS NULL OR cap_usd >= 0),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT course_fallback_spend_pkey PRIMARY KEY (organization_id, course_cohort_id, function, period_key),
  CONSTRAINT course_fallback_spend_function_chk CHECK (function NOT LIKE 'social_moderation%'),
  CONSTRAINT course_fallback_spend_within_cap_chk
    CHECK (cap_usd IS NULL OR spent_usd + reserved_usd <= cap_usd)
);

-- Por dónde salió cada llamada: la key del docente, la de la organización o la de la organización por respaldo.
ALTER TABLE llm.ai_call_log ADD COLUMN routing_reason VARCHAR(16)
  CONSTRAINT ai_call_log_routing_reason_chk CHECK (routing_reason IS NULL OR routing_reason IN ('PERSONAL', 'ORG', 'ORG_FALLBACK'));

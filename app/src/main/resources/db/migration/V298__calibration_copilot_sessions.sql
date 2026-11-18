-- Copiloto de calibración (camino 2, KA2): sesión del docente y sus turnos.
-- La sesión guarda el bundle v2 a medio armar (bundle_draft, solo campos del bundle) y los
-- metadatos del copiloto que no son parte del bundle (draft_meta). Los turnos registran la
-- conversación; el texto del docente y del copiloto se guarda tal cual.
-- Sigue la convención de organización del servicio (V221/V223): organization_id obligatorio.
-- Número definitivo V298 (reparto acordado con el camino 1).

-- 1. Sesiones. Una sesión activa por docente, curso y desafío (challenge_id nulo = curso).
CREATE TABLE llm.calibration_copilot_sessions (
  id               UUID        PRIMARY KEY,
  organization_id  UUID        NOT NULL,
  course_cohort_id UUID        NOT NULL,
  challenge_id     UUID,
  owner_user_id    UUID        NOT NULL,
  stage            TEXT        NOT NULL CHECK (stage IN ('SCOPE', 'FOCUS', 'CRITERIA', 'SKILLS',
                                                        'CASES', 'REHEARSAL', 'SUMMARY', 'DONE', 'ABANDONED')),
  bundle_draft     JSONB       NOT NULL DEFAULT '{}'::jsonb,
  draft_meta       JSONB       NOT NULL DEFAULT '{}'::jsonb,
  revision         BIGINT      NOT NULL DEFAULT 0 CHECK (revision >= 0),
  turn_count       INTEGER     NOT NULL DEFAULT 0 CHECK (turn_count >= 0),
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at       TIMESTAMPTZ NOT NULL
);

-- Sesión activa única por docente, curso y desafío. El nulo de challenge_id se reemplaza por el
-- UUID nulo para que dos sesiones de curso (sin desafío) también choquen.
CREATE UNIQUE INDEX calibration_copilot_sessions_active_uq
  ON llm.calibration_copilot_sessions (owner_user_id, course_cohort_id,
                                       coalesce(challenge_id, '00000000-0000-0000-0000-000000000000'::uuid))
  WHERE stage NOT IN ('DONE', 'ABANDONED');
CREATE INDEX calibration_copilot_sessions_expires_idx ON llm.calibration_copilot_sessions (expires_at);
CREATE INDEX calibration_copilot_sessions_org_idx
  ON llm.calibration_copilot_sessions (organization_id, course_cohort_id);

-- 2. Turnos. Un turno del docente (PENDING) y su respuesta del copiloto (COPILOT) son filas distintas.
CREATE TABLE llm.calibration_copilot_turns (
  id               UUID        PRIMARY KEY,
  session_id       UUID        NOT NULL REFERENCES llm.calibration_copilot_sessions(id) ON DELETE CASCADE,
  organization_id  UUID        NOT NULL,
  course_cohort_id UUID        NOT NULL,
  turn_no          INTEGER     NOT NULL CHECK (turn_no >= 1),
  author           TEXT        NOT NULL CHECK (author IN ('TEACHER', 'COPILOT')),
  kind             TEXT        NOT NULL CHECK (kind IN ('MESSAGE', 'MANUAL_EDIT', 'GENERATE_CASES',
                                                        'REHEARSE', 'STAGE_CHANGE')),
  text             TEXT,
  patch            JSONB,
  quick_options    JSONB,
  focus            TEXT,
  status           TEXT        NOT NULL CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED')),
  error_code       TEXT,
  phase            TEXT,
  progress         JSONB,
  stage_suggestion TEXT,
  job_id           UUID,
  idempotency_key  TEXT,
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (session_id, turn_no)
);
CREATE UNIQUE INDEX calibration_copilot_turns_idempotency_uq
  ON llm.calibration_copilot_turns (session_id, idempotency_key)
  WHERE idempotency_key IS NOT NULL;
CREATE INDEX calibration_copilot_turns_org_idx
  ON llm.calibration_copilot_turns (organization_id, course_cohort_id);

-- 3. Trabajos de la cola del asistente: el copiloto encola sus turnos como COPILOT_TURN.
-- Solo se amplía el CHECK de V171 y V198 (la lista vigente); no se tocan filas ni otras columnas.
ALTER TABLE llm.evaluator_authoring_jobs
  DROP CONSTRAINT evaluator_authoring_jobs_kind_check;
ALTER TABLE llm.evaluator_authoring_jobs
  ADD CONSTRAINT evaluator_authoring_jobs_kind_check
  CHECK (kind IN ('PROMPT_DRAFT', 'GOLDEN_SET_PROPOSAL',
                  'RUBRIC_PREFLIGHT', 'RUBRIC_BUNDLE_PROPOSAL',
                  'COPILOT_TURN'));

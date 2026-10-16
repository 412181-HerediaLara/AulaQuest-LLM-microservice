-- V58 (Carril A, D-132, Fase 5): reproceso durable de una evaluación afectada
-- por un incidente de skill ya resuelto. Incremental sobre V55/V56/V57; no
-- modifica ninguna migración aplicada. Conserva el snapshot original, enlaza el
-- incidente de origen y registra la subcorrida nueva sin mutar el resultado
-- histórico. `course_id`/`course_cohort_id` es la partición transversal.

-- Enlace del incidente que originó el reproceso sobre la obligación evaluada.
-- Es distinto de `incident_id` (V79), que apunta al incidente de indisponibilidad
-- del evaluador que dejó la fila diferida.
ALTER TABLE llm.deferred_evaluations
  ADD COLUMN IF NOT EXISTS origin_incident_id UUID;

ALTER TABLE llm.deferred_evaluations
  ADD CONSTRAINT deferred_evaluations_origin_incident_fk
    FOREIGN KEY (origin_incident_id)
    REFERENCES llm.evaluator_incidents(id) ON DELETE RESTRICT;

CREATE INDEX IF NOT EXISTS deferred_evaluations_origin_incident_idx
  ON llm.deferred_evaluations (origin_incident_id)
  WHERE origin_incident_id IS NOT NULL;

-- Seguimiento durable de cada subcorrida de reproceso. La clave lógica de D4
-- (incidente, versión de skill de origen, intento destino) más la clave de
-- idempotencia determinista hacen que un replay sea un no-op.
CREATE TABLE IF NOT EXISTS llm.skill_incident_reprocessing_runs (
  reprocessing_run_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  origin_incident_id UUID NOT NULL
    REFERENCES llm.evaluator_incidents(id) ON DELETE RESTRICT,
  origin_skill_version_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  target_skill_version_id UUID
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  target_attempt_id UUID NOT NULL
    REFERENCES llm.deferred_evaluations(attempt_id) ON DELETE RESTRICT,
  course_cohort_id UUID NOT NULL,
  idempotency_key VARCHAR(128) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
    CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED')),
  profile_snapshot_id UUID
    REFERENCES llm.evaluation_profile_snapshots(id) ON DELETE RESTRICT,
  snapshot_content JSONB,
  failure_reason VARCHAR(64),
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  started_at TIMESTAMPTZ,
  completed_at TIMESTAMPTZ,
  UNIQUE (idempotency_key),
  UNIQUE (origin_incident_id, origin_skill_version_id, target_attempt_id),
  CHECK (completed_at IS NULL OR status IN ('COMPLETED', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS skill_incident_reprocessing_runs_course_idx
  ON llm.skill_incident_reprocessing_runs (course_cohort_id, status, created_at);
CREATE INDEX IF NOT EXISTS skill_incident_reprocessing_runs_incident_idx
  ON llm.skill_incident_reprocessing_runs (origin_incident_id, created_at DESC);

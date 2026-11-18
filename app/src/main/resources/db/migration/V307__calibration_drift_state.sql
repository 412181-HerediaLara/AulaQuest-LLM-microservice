-- Deriva del evaluador por las correcciones del docente (evaluador sostenible, V3).
-- Una fila por corrida de calibración con evaluaciones corregidas: recuerda si ya avisó
-- "conviene recalibrar" (CALIBRATION_DRIFT_DETECTED) para no repetir el aviso con cada corrección
-- y poder avisar de nuevo solo si la distancia bajó de los umbrales y volvió a pasarlos.
-- La ventana de correcciones no se guarda: se lee de evaluation_corrections.
-- Sigue la convención de organización del servicio (V221/V298): organization_id obligatorio.
-- calibration_run_id sin FK, igual que published_evaluations.calibration_run_id (V301).
CREATE TABLE llm.calibration_drift_state (
  calibration_run_id UUID        PRIMARY KEY,
  course_cohort_id   UUID        NOT NULL,
  organization_id    UUID        NOT NULL,
  alerted            BOOLEAN     NOT NULL DEFAULT FALSE,
  emissions          INTEGER     NOT NULL DEFAULT 0 CHECK (emissions >= 0),
  sample_count       INTEGER     NOT NULL DEFAULT 0 CHECK (sample_count >= 0),
  alerted_at         TIMESTAMPTZ,
  created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
  -- Un aviso vigente implica al menos una emisión.
  CONSTRAINT calibration_drift_state_alert_chk CHECK (NOT alerted OR emissions >= 1)
);

CREATE INDEX calibration_drift_state_org_course_idx
  ON llm.calibration_drift_state (organization_id, course_cohort_id);

COMMENT ON TABLE llm.calibration_drift_state IS
  'Estado del aviso de deriva por corrida de calibración: si ya avisó y cuántas veces.';

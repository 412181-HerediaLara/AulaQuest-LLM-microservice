-- Evaluador sostenible (1a, R1): dudas de la IA sobre una nota.
-- Cuando las repeticiones del evaluador no se ponen de acuerdo, la evaluación se guarda igual en
-- published_evaluations (la mediana) y lo que se retiene es su publicación. Esta tabla registra la
-- duda, su plazo de liberación y cómo se resolvió. Una fila por intento.
-- Sigue la convención de organización del servicio (V221/V298): organization_id obligatorio.
-- Número definitivo V301 (reparto del plan de ejecución del evaluador sostenible).

CREATE TABLE llm.evaluation_doubts (
  attempt_id             UUID        PRIMARY KEY,
  evaluation_id          UUID        NOT NULL REFERENCES llm.published_evaluations(id) ON DELETE RESTRICT,
  organization_id        UUID        NOT NULL,
  course_cohort_id       UUID        NOT NULL,
  challenge_id           UUID,
  calibration_run_id     UUID,
  state                  TEXT        NOT NULL
    CHECK (state IN ('UNDER_REVIEW', 'CONFIRMED', 'CORRECTED', 'AUTO_RELEASED', 'NOT_HELD')),
  -- Notas por repetición: [{"final_score": 72, "dimensions": {"clarity": 70, ...}}, ...]
  repetitions            JSONB       NOT NULL
    CHECK (jsonb_typeof(repetitions) = 'array' AND jsonb_array_length(repetitions) >= 2),
  disagreeing_dimensions TEXT[]      NOT NULL DEFAULT '{}',
  release_due_at         TIMESTAMPTZ NOT NULL,
  resolved_at            TIMESTAMPTZ,
  resolved_by            UUID,
  correction_id          UUID        REFERENCES llm.evaluation_corrections(id) ON DELETE RESTRICT,
  created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
  -- Solo una duda abierta carece de resolución; las demás la tienen.
  CONSTRAINT evaluation_doubts_resolution_chk
    CHECK ((state = 'UNDER_REVIEW') = (resolved_at IS NULL)),
  -- Quien resuelve es un docente (CONFIRMED y CORRECTED) o nadie (AUTO_RELEASED y NOT_HELD),
  -- y solo CORRECTED deja la corrección registrada.
  CONSTRAINT evaluation_doubts_actor_chk
    CHECK ((state IN ('CONFIRMED', 'CORRECTED')) = (resolved_by IS NOT NULL)
       AND (state = 'CORRECTED') = (correction_id IS NOT NULL))
);

-- La evaluación tiene a lo sumo una duda (la del intento, que es único por evaluación).
CREATE UNIQUE INDEX evaluation_doubts_evaluation_uq ON llm.evaluation_doubts (evaluation_id);

-- El worker de vencimiento solo mira las dudas abiertas, ordenadas por su plazo.
CREATE INDEX evaluation_doubts_due_idx
  ON llm.evaluation_doubts (release_due_at) WHERE state = 'UNDER_REVIEW';

-- La cola del docente filtra por organización, curso y estado.
CREATE INDEX evaluation_doubts_org_course_idx
  ON llm.evaluation_doubts (organization_id, course_cohort_id, state);

COMMENT ON TABLE llm.evaluation_doubts IS
  'Duda de la IA sobre la nota de un intento: retiene su publicación hasta que el docente resuelve o vence el plazo.';

-- Calibración con que se evaluó (E3). Nullable: las evaluaciones previas no la tienen y quien
-- publica la escribe recién desde la ola 2. La tabla es append-only; agregar la columna no
-- dispara el trigger de filas.
ALTER TABLE llm.published_evaluations
  ADD COLUMN calibration_run_id UUID;

COMMENT ON COLUMN llm.published_evaluations.calibration_run_id IS
  'Corrida de calibración vigente cuando se evaluó el intento; nula en evaluaciones previas.';

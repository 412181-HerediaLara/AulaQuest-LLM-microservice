-- Cuaderno del alumno: estado de cada pregunta, para poder cancelarla. Un pedido de cancelar
-- puede llegar a otra réplica que la que está respondiendo, así que el estado vive en la base.
-- request_key es la Idempotency-Key del turno. Cancelar y terminar son dos UPDATE sobre la
-- misma fila con la condición status = 'RUNNING': gana el primero y el otro no toca nada.
-- Las filas se limpian después de un día (ver created_at).

CREATE TABLE llm.notebook_turns (
  organization_id  UUID        NOT NULL,
  course_cohort_id UUID        NOT NULL,
  learner_id       UUID        NOT NULL,
  request_key      UUID        NOT NULL,
  status           VARCHAR(12) NOT NULL CHECK (status IN ('RUNNING', 'CANCELLED', 'DONE')),
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (organization_id, course_cohort_id, learner_id, request_key)
);

CREATE INDEX notebook_turns_created_idx ON llm.notebook_turns (organization_id, created_at);

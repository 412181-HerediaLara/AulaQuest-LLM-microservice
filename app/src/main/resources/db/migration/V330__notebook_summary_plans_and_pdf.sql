-- Cuaderno del alumno, SDD 22 (aprobado por la dueña del servicio el 2026-11-22): el plan de cada
-- resumen y el resumen en PDF. Tablas nuevas, dos columnas nuevas por configuración y el CHECK de
-- kind ampliado: ninguna fila existente cambia y el PDF arranca apagado en todas las organizaciones.

-- Un PDF generado es una fuente propia más (kind = PDF); ocupa un lugar del tope de archivos.
ALTER TABLE llm.notebook_sources DROP CONSTRAINT notebook_sources_kind_check;
ALTER TABLE llm.notebook_sources ADD CONSTRAINT notebook_sources_kind_check
  CHECK (kind IN ('FILE', 'LINK', 'VIDEO', 'NOTE', 'PDF'));

-- El plan de un resumen: uno por mensaje summary, atado a esa versión. Borrar el mensaje (o su
-- conversación) borra su plan.
CREATE TABLE llm.notebook_summary_plans (
  message_id       UUID        PRIMARY KEY REFERENCES llm.agent_chat_messages (id) ON DELETE CASCADE,
  organization_id  UUID        NOT NULL,
  course_cohort_id UUID        NOT NULL,
  learner_id       UUID        NOT NULL,
  plan             JSONB       NOT NULL,
  version          INT         NOT NULL DEFAULT 1 CHECK (version > 0),
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX notebook_summary_plans_owner_idx
  ON llm.notebook_summary_plans (course_cohort_id, learner_id);

-- Trabajo de generación de un PDF: congela el plan, la configuración y las fuentes elegidas al
-- pedirlo. Se reclama con SKIP LOCKED. Borrar la fuente cancela el trabajo.
CREATE TABLE llm.notebook_pdf_jobs (
  id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
  source_id        UUID         NOT NULL UNIQUE REFERENCES llm.notebook_sources (id) ON DELETE CASCADE,
  organization_id  UUID         NOT NULL,
  course_cohort_id UUID         NOT NULL,
  learner_id       UUID         NOT NULL,
  message_id       UUID         REFERENCES llm.agent_chat_messages (id) ON DELETE SET NULL,
  conversation_id  UUID,
  plan_snapshot    JSONB        NOT NULL,
  config           JSONB        NOT NULL,
  selection        JSONB        NOT NULL,
  lane             VARCHAR(16)  NOT NULL CHECK (lane IN ('COURSE', 'STUDENT_KEY')),
  charge           JSONB,
  state            VARCHAR(8)   NOT NULL DEFAULT 'QUEUED'
                     CHECK (state IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED')),
  failure_code     VARCHAR(64),
  attempts         INT          NOT NULL DEFAULT 0,
  next_attempt_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
  claim_token      UUID,
  claimed_until    TIMESTAMPTZ,
  idempotency_key  UUID         NOT NULL,
  request_id       VARCHAR(128),
  traceparent      VARCHAR(55),
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  CONSTRAINT notebook_pdf_jobs_key_uq UNIQUE (course_cohort_id, learner_id, idempotency_key)
);
CREATE INDEX notebook_pdf_jobs_claim_idx
  ON llm.notebook_pdf_jobs (state, next_attempt_at) WHERE state IN ('QUEUED', 'RUNNING');
-- Un solo PDF en preparación por alumno y curso.
CREATE UNIQUE INDEX notebook_pdf_jobs_active_uq
  ON llm.notebook_pdf_jobs (course_cohort_id, learner_id) WHERE state IN ('QUEUED', 'RUNNING');

-- El archivo que se descarga: a diferencia de notebook_source_uploads, no se borra al indexar.
CREATE TABLE llm.notebook_source_files (
  source_id  UUID         PRIMARY KEY REFERENCES llm.notebook_sources (id) ON DELETE CASCADE,
  media_type VARCHAR(127) NOT NULL,
  bytes      BYTEA        NOT NULL,
  size_bytes BIGINT       NOT NULL CHECK (size_bytes > 0),
  page_count INT          NOT NULL CHECK (page_count > 0)
);

-- Lo que fija el docente: NULL toma lo de la organización, como V304.
ALTER TABLE llm.notebook_course_settings
  ADD COLUMN pdf_enabled   BOOLEAN,
  ADD COLUMN pdf_max_pages INT CHECK (pdf_max_pages > 0);

-- Lo que fija el ADMIN para la organización. El DEFAULT deja apagado el PDF.
ALTER TABLE llm.notebook_platform_settings
  ADD COLUMN pdf_enabled   BOOLEAN NOT NULL DEFAULT false,
  ADD COLUMN pdf_max_pages INT     NOT NULL DEFAULT 10 CHECK (pdf_max_pages > 0);

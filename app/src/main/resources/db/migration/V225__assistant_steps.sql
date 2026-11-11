-- Levelled AI assistance (ASSISTED / AGENT): the assistant domain of the AI call log, the
-- persistent daily quota per student and level, and the registry of assistant turns, steps and
-- tool calls. The registry keeps hashes and sizes only: no student code, prompt or answer text.
ALTER TABLE llm.ai_call_log DROP CONSTRAINT ai_call_log_domain_check;
ALTER TABLE llm.ai_call_log ADD CONSTRAINT ai_call_log_domain_check
  CHECK (domain IN ('tutor', 'agent', 'personalized_challenge', 'evaluator', 'rag',
    'moderation', 'generator', 'open_answer_grader', 'platform', 'unattributed',
    'practical_grader', 'authoring', 'assistant'));

CREATE TABLE llm.assistant_usage_daily (
  organization_id UUID        NOT NULL,
  learner_id      UUID        NOT NULL,
  assistance      VARCHAR(16) NOT NULL CHECK (assistance IN ('SOCRATIC_TUTOR', 'ASSISTED', 'AGENT')),
  usage_day       DATE        NOT NULL,
  steps           INTEGER     NOT NULL DEFAULT 0 CHECK (steps >= 0),
  PRIMARY KEY (organization_id, learner_id, assistance, usage_day)
);

CREATE TABLE llm.assistant_turn (
  id              UUID        PRIMARY KEY,
  organization_id UUID        NOT NULL,
  attempt_id      UUID        NOT NULL,
  learner_id      UUID        NOT NULL,
  course_cohort_id UUID,
  assistance      VARCHAR(16) NOT NULL CHECK (assistance IN ('SOCRATIC_TUTOR', 'ASSISTED', 'AGENT')),
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX assistant_turn_attempt_idx ON llm.assistant_turn (organization_id, attempt_id, created_at);

CREATE TABLE llm.assistant_step (
  id               UUID        PRIMARY KEY,
  organization_id  UUID        NOT NULL,
  turn_id          UUID        NOT NULL REFERENCES llm.assistant_turn(id) ON DELETE CASCADE,
  idempotency_key  UUID        NOT NULL,
  status           VARCHAR(16) NOT NULL CHECK (status IN ('RUNNING', 'COMPLETED', 'CANCELLED', 'FAILED')),
  intent_label     VARCHAR(24),
  finish_reason    VARCHAR(16),
  request_hash     VARCHAR(80) NOT NULL,
  request_bytes    INTEGER     NOT NULL CHECK (request_bytes >= 0),
  response_hash    VARCHAR(80),
  response_bytes   INTEGER CHECK (response_bytes >= 0),
  code_blocks      INTEGER     NOT NULL DEFAULT 0 CHECK (code_blocks >= 0),
  prompt_tokens    INTEGER CHECK (prompt_tokens >= 0),
  completion_tokens INTEGER CHECK (completion_tokens >= 0),
  latency_ms       BIGINT CHECK (latency_ms >= 0),
  provider         VARCHAR(64),
  model            VARCHAR(128),
  prompt_version   VARCHAR(50),
  cached_tokens    INTEGER CHECK (cached_tokens >= 0),
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (organization_id, idempotency_key)
);
CREATE INDEX assistant_step_turn_idx ON llm.assistant_step (turn_id, created_at);

CREATE TABLE llm.assistant_tool_call (
  id              UUID        PRIMARY KEY,
  organization_id UUID        NOT NULL,
  step_id         UUID        NOT NULL REFERENCES llm.assistant_step(id) ON DELETE CASCADE,
  call_id         VARCHAR(128) NOT NULL,
  tool_name       VARCHAR(128) NOT NULL,
  arguments_hash  VARCHAR(80) NOT NULL,
  arguments_bytes INTEGER     NOT NULL CHECK (arguments_bytes >= 0),
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX assistant_tool_call_step_idx ON llm.assistant_tool_call (step_id);

-- Input tokens served from the provider prompt cache, as reported by the provider (null when unknown).
ALTER TABLE llm.ai_call_log ADD COLUMN cached_tokens INTEGER CHECK (cached_tokens >= 0);

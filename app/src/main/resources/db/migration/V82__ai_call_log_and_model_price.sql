-- V82__ai_call_log_and_model_price.sql
-- Registro persistente de cada llamada de IA del Gateway (HU N, Fase 1 de consumo y costo de IA) y
-- precios por modelo configurables. Sin columnas de prompt, respuesta ni credenciales: solo
-- metadatos de la llamada. Dominio, curso y usuario son opcionales (llamadas anteriores o de
-- funciones que todavía no los informan se guardan como 'unattributed').

CREATE TABLE llm.ai_model_price (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  provider VARCHAR(64) NOT NULL,
  model VARCHAR(128) NOT NULL,
  usd_per_1k_input NUMERIC(12,6) NOT NULL CHECK (usd_per_1k_input >= 0),
  usd_per_1k_output NUMERIC(12,6) NOT NULL CHECK (usd_per_1k_output >= 0),
  effective_from TIMESTAMPTZ NOT NULL DEFAULT now(),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_ai_model_price_current
  ON llm.ai_model_price (provider, model, effective_from);

CREATE TABLE llm.ai_call_log (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  occurred_at TIMESTAMPTZ NOT NULL,
  function_key VARCHAR(32) NOT NULL,
  provider VARCHAR(64) NOT NULL,
  model VARCHAR(128) NOT NULL,
  domain VARCHAR(32) NOT NULL DEFAULT 'unattributed'
    CHECK (domain IN ('tutor','agent','personalized_challenge','evaluator','rag',
      'moderation','generator','open_answer_grader','platform','unattributed')),
  course_cohort_id UUID,
  user_id UUID,
  course_ai_enabled BOOLEAN,
  input_tokens INTEGER NOT NULL CHECK (input_tokens >= 0),
  output_tokens INTEGER NOT NULL CHECK (output_tokens >= 0),
  cost_usd NUMERIC(16,8) NOT NULL CHECK (cost_usd >= 0),
  latency_ms BIGINT NOT NULL CHECK (latency_ms >= 0),
  outcome VARCHAR(32) NOT NULL,
  attempts INTEGER NOT NULL CHECK (attempts >= 0),
  request_id VARCHAR(128),
  traceparent VARCHAR(255)
);

CREATE INDEX ai_call_log_time_idx ON llm.ai_call_log (occurred_at);
CREATE INDEX ai_call_log_course_time_idx ON llm.ai_call_log (course_cohort_id, occurred_at);
CREATE INDEX ai_call_log_domain_time_idx ON llm.ai_call_log (domain, occurred_at);

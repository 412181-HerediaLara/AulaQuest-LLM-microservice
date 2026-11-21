-- Las llamadas previas con domain=agent no distinguen cuaderno, chat ni menciones.
ALTER TABLE llm.ai_call_log
  ADD COLUMN notebook_credit_usage BOOLEAN NOT NULL DEFAULT FALSE;

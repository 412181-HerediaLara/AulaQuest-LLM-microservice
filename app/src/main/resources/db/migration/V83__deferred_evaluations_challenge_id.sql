-- V83__deferred_evaluations_challenge_id.sql
-- Desafío del intento diferido (US #4463, tarea #761): el reintento revalida la calibración
-- del desafío antes de invocar al modelo, y para eso la cola tiene que recordarlo. Nullable
-- y sin default: las filas ya encoladas y los avisos sin challengeId siguen reintentándose
-- sin compuerta, como hasta ahora.

ALTER TABLE llm.deferred_evaluations
  ADD COLUMN IF NOT EXISTS challenge_id UUID;

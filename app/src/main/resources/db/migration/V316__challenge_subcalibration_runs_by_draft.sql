-- KD1: la calibración propia de un desafío por la vía nueva (bundle CHALLENGE, B3)
-- no tiene overlay: se liga al borrador del que salió la corrida. Aditiva: no toca
-- filas existentes (las corridas con overlay conservan overlay_id y quedan con
-- draft_id nulo).
ALTER TABLE llm.challenge_subcalibration_runs
  ALTER COLUMN overlay_id DROP NOT NULL;

ALTER TABLE llm.challenge_subcalibration_runs
  ADD COLUMN draft_id UUID REFERENCES llm.calibration_drafts(draft_id) ON DELETE RESTRICT;

ALTER TABLE llm.challenge_subcalibration_runs
  ADD CONSTRAINT challenge_subcalibration_runs_origin_chk
  CHECK (overlay_id IS NOT NULL OR draft_id IS NOT NULL);

CREATE INDEX challenge_subcalibration_runs_draft_idx
  ON llm.challenge_subcalibration_runs (draft_id)
  WHERE draft_id IS NOT NULL;

-- Rúbrica propia de un desafío por B3: sigue siendo una familia de alcance COURSE
-- (el ciclo de borrador y publicación de los packs solo existe para ese alcance),
-- pero queda marcada con su desafío para no aparecer en la lista de rúbricas del
-- curso que ve el docente.
ALTER TABLE llm.rubric_families
  ADD COLUMN owner_challenge_id UUID;

CREATE INDEX rubric_families_owner_challenge_idx
  ON llm.rubric_families (owner_challenge_id)
  WHERE owner_challenge_id IS NOT NULL;

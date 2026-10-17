-- T03 (auditoría EP-09): idempotencia de las corridas del benchmark del RAG.
-- Dos envíos concurrentes con la misma clave de idempotencia producen una única
-- corrida: la primera gana la clave y la segunda relee la corrida existente.
ALTER TABLE llm.rag_benchmark_runs ADD COLUMN idempotency_key VARCHAR(200);

CREATE UNIQUE INDEX rag_benchmark_runs_idempotency_key_idx
  ON llm.rag_benchmark_runs (idempotency_key)
  WHERE idempotency_key IS NOT NULL;

-- G03: reclamar fragmentos sin retener una transacción durante embeddings externos.
-- Los vectores, documentos y modelos existentes conservan su significado.
ALTER TABLE llm.rag_chunks
  ADD COLUMN reindex_claim_token UUID,
  ADD COLUMN reindex_claim_until TIMESTAMPTZ,
  ADD CONSTRAINT rag_chunks_reindex_claim_pair CHECK (
    (reindex_claim_token IS NULL) = (reindex_claim_until IS NULL)
  );

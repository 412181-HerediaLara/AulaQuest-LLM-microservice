-- LLM-EP09-H04 (Taiga #3955): parámetros de la política de respaldo del chat RAG
-- (domain/rag/SupportPolicy), editables por ADMIN sin redeploy (RF-IA-24: configuración global).
-- Una sola fila (id = 1). Los CHECK replican las invariantes del constructor de SupportPolicy para
-- que ni un UPDATE manual deje la política en un estado que el dominio rechazaría.
CREATE TABLE rag_support_settings (
  id SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
  -- Similitud coseno mínima para que un fragmento cuente como respaldo.
  min_score DOUBLE PRECISION NOT NULL CHECK (min_score >= -1 AND min_score <= 1),
  -- Fragmentos mejor puntuados que se consideran.
  top_k INT NOT NULL CHECK (top_k >= 1),
  -- Fragmentos sobre el umbral que hacen falta para responder.
  min_chunks INT NOT NULL CHECK (min_chunks >= 1 AND min_chunks <= top_k),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  -- NULL = valores de esta migración, nunca editados por un ADMIN.
  updated_by_user_id UUID
);

-- Defaults (a calibrar con #3999): con multilingual-e5-base (ADR-023) un pasaje no relacionado dio
-- ~0,71 y uno relacionado ~0,80 en la prueba E2E del PR #35; top_k = CONTEXT_TOP_K del chat.
INSERT INTO rag_support_settings (id, min_score, top_k, min_chunks) VALUES (1, 0.78, 8, 1);

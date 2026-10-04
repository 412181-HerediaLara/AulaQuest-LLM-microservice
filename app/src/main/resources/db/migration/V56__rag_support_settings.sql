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

-- Defaults PERMISIVOS hasta calibrar (#3999): min_score = -1 cuenta todo fragmento recuperado, así que
-- solo se abstiene si la búsqueda no trae ninguno y /rag/chat responde como antes de esta HU. Con
-- multilingual-e5-base (ADR-023) un pasaje no relacionado dio ~0,71 y uno relacionado ~0,80 en la
-- prueba E2E del PR #35: un margen de menos de 0,1 haría abstenciones falsas con un umbral fijado a
-- ciegas. Después de calibrar, un ADMIN lo endurece con PUT /api/llm/admin/rag/support-policy, sin
-- redeploy. top_k = CONTEXT_TOP_K histórico del chat.
INSERT INTO rag_support_settings (id, min_score, top_k, min_chunks) VALUES (1, -1, 8, 1);

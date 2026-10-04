-- LLM-EP09-H04 (Taiga #3960): marca de fragmentos del material con patrones de instrucción
-- (InputGuard.isSuspicious: "ignorá tus reglas", delimitadores falsos, base64 legible...).
-- El material del docente puede traer texto que intenta dar órdenes al tutor; la marca se guarda
-- en la ingesta para poder auditarlo y, si el ADMIN lo activa, sacarlo del contexto.
ALTER TABLE rag_chunks ADD COLUMN instruction_suspect BOOLEAN NOT NULL DEFAULT false;

-- Exclusión de fragmentos marcados del contexto del chat: apagada por defecto (un falso positivo
-- dejaría al alumno sin material legítimo), se activa por GET/PUT /admin/rag/support-policy.
ALTER TABLE rag_support_settings ADD COLUMN exclude_suspect_chunks BOOLEAN NOT NULL DEFAULT false;

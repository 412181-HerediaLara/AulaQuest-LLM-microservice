-- LLM-S18-H01 #4050: habilitación del @agente por curso-cohorte.
-- Solo se consulta con llm.agent.enablement-mode=per-course; con el modo por defecto (all) el
-- agente responde en todos los cursos, como hasta ahora. Un curso sin fila o con enabled=false
-- se ignora sin llamar al RAG ni al modelo.
CREATE TABLE IF NOT EXISTS llm.course_agent_settings (
  course_cohort_id UUID        PRIMARY KEY,
  enabled          BOOLEAN     NOT NULL DEFAULT false,
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_by       VARCHAR(255) NOT NULL DEFAULT 'SYSTEM'
);

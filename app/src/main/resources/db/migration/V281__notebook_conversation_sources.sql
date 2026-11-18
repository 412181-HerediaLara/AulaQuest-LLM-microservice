-- Cuaderno del alumno: la selección de fuentes de cada conversación se guarda en el servidor.
-- La conversación por defecto es implícita (no tiene fila en agent_chat_conversations), así que
-- su selección es la fila con conversation_id NULL. document_ids NULL significa «todo el
-- material del curso», igual que en la pregunta. Son arreglos sin llaves foráneas a propósito:
-- las fuentes que dejan de existir (una fuente propia borrada, un documento retirado) se
-- descartan al leer y nada guardado se borra.

CREATE TABLE llm.notebook_conversation_sources (
  id               UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id  UUID        NOT NULL,
  course_cohort_id UUID        NOT NULL,
  learner_id       UUID        NOT NULL,
  conversation_id  UUID        REFERENCES llm.agent_chat_conversations (id) ON DELETE CASCADE,
  document_ids     UUID[],
  own_source_ids   UUID[]      NOT NULL DEFAULT '{}',
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Una selección por alumno y curso para la conversación por defecto.
CREATE UNIQUE INDEX notebook_conversation_sources_default_uq
  ON llm.notebook_conversation_sources (organization_id, course_cohort_id, learner_id)
  WHERE conversation_id IS NULL;

-- Una selección por conversación.
CREATE UNIQUE INDEX notebook_conversation_sources_conversation_uq
  ON llm.notebook_conversation_sources (conversation_id)
  WHERE conversation_id IS NOT NULL;

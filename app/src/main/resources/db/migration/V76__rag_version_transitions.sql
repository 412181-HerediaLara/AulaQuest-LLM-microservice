-- HU #3978, tarea #3986: auditoría de las transiciones de versión de material (quién, cuándo, de qué
-- estado a cuál y por qué). Se escribe en la misma transacción que la transición: cuando una versión
-- queda indexada (ready), cuando se activa (y la anterior vuelve a ready) y cuando se retira.
-- Append-only: el trigger rechaza UPDATE y DELETE con la misma función que las tablas de V1, y no hay
-- FK a rag_documents para que el historial sobreviva a cualquier limpieza de documentos.
CREATE TABLE IF NOT EXISTS rag_version_transitions (
  id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
  -- Orden de registro sin empates: varias transiciones comparten transacción.
  seq              BIGINT       GENERATED ALWAYS AS IDENTITY,
  course_cohort_id UUID         NOT NULL,
  document_id      UUID         NOT NULL,
  content_id       VARCHAR(255),
  version          INT          NOT NULL,
  from_state       VARCHAR(16)  CHECK (from_state IN ('queued', 'running', 'failed', 'ready',
                                  'active', 'retired')),
  to_state         VARCHAR(16)  NOT NULL CHECK (to_state IN ('queued', 'running', 'failed',
                                  'ready', 'active', 'retired')),
  actor_user_id    UUID,
  reason           VARCHAR(500) NOT NULL,
  request_id       VARCHAR(128),
  traceparent      VARCHAR(55),
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX IF NOT EXISTS rag_version_transitions_material_idx
  ON rag_version_transitions (course_cohort_id, content_id, seq);
CREATE INDEX IF NOT EXISTS rag_version_transitions_document_idx
  ON rag_version_transitions (document_id, seq);

CREATE TRIGGER rag_version_transitions_append_only
  BEFORE UPDATE OR DELETE ON rag_version_transitions
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();

-- V220: RAG de manuales de la plataforma (chatbot de ayuda)
-- Tablas para manuales de ayuda en PDF, fragmentos vectorizados y sesiones de chat multi-turno.

CREATE TABLE llm.help_manuals (
  id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  scope            VARCHAR(12)  NOT NULL CHECK (scope IN ('PLATFORM', 'ORGANIZATION')),
  organization_id  UUID,
  audience         VARCHAR(24)  NOT NULL,          -- STUDENT | PROFESSOR | GESTOR | ADMIN
  version          INT          NOT NULL CHECK (version >= 1),
  status           VARCHAR(12)  NOT NULL CHECK (status IN ('INDEXING','ACTIVE','RETIRED','FAILED')),
  file_name        VARCHAR(255) NOT NULL,
  file_size_bytes  BIGINT       NOT NULL,
  page_count       INT          NOT NULL DEFAULT 0,
  chunk_count      INT          NOT NULL DEFAULT 0,
  pdf_bytes        BYTEA        NOT NULL,
  failure_reason   VARCHAR(500),
  uploaded_by      UUID         NOT NULL,
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  activated_at     TIMESTAMPTZ,
  -- Ultimo avance de la indexacion (asincrona): el reaper falla las que dejan de avanzar.
  progress_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
  CONSTRAINT help_manuals_scope_org_chk CHECK (
    (scope = 'PLATFORM'     AND organization_id IS NULL) OR
    (scope = 'ORGANIZATION' AND organization_id IS NOT NULL))
);

-- A lo sumo una versión ACTIVA por (alcance, audiencia). Parcial para soportar NULL.
CREATE UNIQUE INDEX help_manuals_one_active_platform_uk
  ON llm.help_manuals (audience) WHERE status = 'ACTIVE' AND organization_id IS NULL;
CREATE UNIQUE INDEX help_manuals_one_active_org_uk
  ON llm.help_manuals (organization_id, audience) WHERE status = 'ACTIVE' AND organization_id IS NOT NULL;
CREATE UNIQUE INDEX help_manuals_version_platform_uk
  ON llm.help_manuals (audience, version) WHERE organization_id IS NULL;
CREATE UNIQUE INDEX help_manuals_version_org_uk
  ON llm.help_manuals (organization_id, audience, version) WHERE organization_id IS NOT NULL;

CREATE TABLE llm.help_manual_chunks (
  id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  manual_id    UUID NOT NULL REFERENCES llm.help_manuals(id) ON DELETE CASCADE,
  page_number  INT  NOT NULL,
  chunk_index  INT  NOT NULL,
  content      TEXT NOT NULL,
  -- Estructura del manual: grupo (área), funcionalidad (ej. 12.2) y bloque (1 de 5).
  -- La numeración es propia de cada manual; la clave es (manual_id, feature_number).
  group_number    INT          NOT NULL,
  group_title     VARCHAR(300) NOT NULL,
  feature_number  VARCHAR(16)  NOT NULL,
  feature_title   VARCHAR(300) NOT NULL,
  block_type      VARCHAR(16)  NOT NULL
    CHECK (block_type IN ('LOGICA','UBICACION','PROCEDIMIENTO','RESULTADO','ERRORES')),
  embedding    vector(768)
);
CREATE INDEX help_manual_chunks_manual_idx ON llm.help_manual_chunks (manual_id);
CREATE INDEX help_manual_chunks_feature_idx ON llm.help_manual_chunks (manual_id, feature_number);
CREATE INDEX help_manual_chunks_hnsw_idx
  ON llm.help_manual_chunks USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64);

CREATE TABLE llm.help_chat_sessions (
  id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id  UUID NOT NULL,
  user_id          UUID NOT NULL,
  audience         VARCHAR(24) NOT NULL,
  last_feature_number VARCHAR(16),
  -- Opciones que el chat ofrecio al aclarar (numeros de funcionalidad separados por coma)
  -- y texto pendiente de una respuesta larga; se limpian en el turno siguiente.
  pending_options      VARCHAR(100),
  pending_continuation TEXT,
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_activity_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at       TIMESTAMPTZ NOT NULL
);
CREATE INDEX help_chat_sessions_owner_idx ON llm.help_chat_sessions (organization_id, user_id);
CREATE INDEX help_chat_sessions_expiry_idx ON llm.help_chat_sessions (expires_at);

CREATE TABLE llm.help_chat_messages (
  id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  session_id  UUID NOT NULL REFERENCES llm.help_chat_sessions(id) ON DELETE CASCADE,
  role        VARCHAR(10) NOT NULL CHECK (role IN ('user','assistant')),
  content     TEXT NOT NULL,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX help_chat_messages_session_idx ON llm.help_chat_messages (session_id, created_at);

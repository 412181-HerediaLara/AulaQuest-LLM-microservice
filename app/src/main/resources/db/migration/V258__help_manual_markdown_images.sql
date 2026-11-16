ALTER TABLE llm.help_manuals
  ADD COLUMN source_format VARCHAR(12) NOT NULL DEFAULT 'PDF'
    CHECK (source_format IN ('PDF', 'MARKDOWN')),
  ADD COLUMN publish_report JSONB;

COMMENT ON COLUMN llm.help_manuals.pdf_bytes IS
  'Original PDF bytes, or original manual.md in UTF-8 for MARKDOWN manuals';

CREATE TABLE llm.help_manual_images (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  manual_id UUID NOT NULL REFERENCES llm.help_manuals(id) ON DELETE CASCADE,
  sha256 CHAR(64) NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
  content_type VARCHAR(16) NOT NULL CHECK (content_type IN ('image/webp', 'image/png', 'image/jpeg')),
  byte_size INT NOT NULL CHECK (byte_size BETWEEN 1 AND 1048576),
  width INT NOT NULL CHECK (width BETWEEN 1 AND 2000),
  height INT NOT NULL CHECK (height BETWEEN 1 AND 2000),
  image_bytes BYTEA NOT NULL,
  UNIQUE (manual_id, sha256)
);

CREATE TABLE llm.help_manual_step_details (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  manual_id UUID NOT NULL REFERENCES llm.help_manuals(id) ON DELETE CASCADE,
  feature_number VARCHAR(16) NOT NULL,
  block_type VARCHAR(16) NOT NULL CHECK (block_type IN ('UBICACION', 'PROCEDIMIENTO')),
  step_index INT NOT NULL CHECK (step_index >= 0),
  rich_text TEXT,
  image_id UUID REFERENCES llm.help_manual_images(id) ON DELETE CASCADE,
  alt_text VARCHAR(300),
  highlight_zones JSONB NOT NULL DEFAULT '[]'::jsonb,
  CHECK (rich_text IS NOT NULL OR image_id IS NOT NULL),
  CHECK ((image_id IS NULL) = (alt_text IS NULL)),
  UNIQUE (manual_id, feature_number, block_type, step_index)
);

CREATE INDEX idx_help_manual_step_details_manual_feature
  ON llm.help_manual_step_details (manual_id, feature_number);

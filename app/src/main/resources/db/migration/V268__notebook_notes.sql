-- Cuaderno del alumno (SDD 18, F7): notas propias que el alumno escribe en el editor.
-- Una nota es una fuente propia más (kind = NOTE): se lee con el mismo worker y se
-- borra con la misma cascada. A diferencia de un archivo, su texto se conserva para
-- que el editor pueda reabrirla; se elimina con la fuente y con la cohorte al archivarse.

ALTER TABLE llm.notebook_sources DROP CONSTRAINT notebook_sources_kind_check;
ALTER TABLE llm.notebook_sources ADD CONSTRAINT notebook_sources_kind_check
  CHECK (kind IN ('FILE', 'LINK', 'VIDEO', 'NOTE'));

-- Hereda la organización, el curso y el alumno de notebook_sources: solo se llega a una
-- nota a través de su fuente, que ya filtra por dueño.
CREATE TABLE llm.notebook_note_texts (
  source_id  UUID        PRIMARY KEY REFERENCES llm.notebook_sources (id) ON DELETE CASCADE,
  format     VARCHAR(4)  NOT NULL CHECK (format IN ('TXT', 'MD', 'HTML')),
  body       TEXT        NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

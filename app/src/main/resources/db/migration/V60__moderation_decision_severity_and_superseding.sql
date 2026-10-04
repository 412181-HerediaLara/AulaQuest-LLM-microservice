-- MOD-H02 · EP-08: Esquema de decisiones con severidad, reemplazo de PENDING (append-only) y columnas del plan B (E-7).
--
-- 1) severity: BAJA/MEDIA/ALTA, nullable. Las decisiones v1.1 no tienen severidad; NULL dice la verdad
--    ("se decidió antes de que existiera la severidad"). También es NULL en PENDING.
-- 2) supersedes_id: FK a la misma tabla. La decisión final que reemplaza a un PENDING es una fila
--    nueva que apunta a la anterior; nada se edita (append-only, H-8e).
-- 3) Sin columnas de texto del candidato (minimización de datos, E-7): la evidencia es de chat.
-- 4) Índice único compuesto (message_id, supersedes_id) NULLS NOT DISTINCT (Postgres 15+): impide dos
--    "primeras decisiones" con la misma clave de idempotencia y habilita el superseding.

ALTER TABLE llm.moderation_decisions
  ADD COLUMN IF NOT EXISTS severity VARCHAR(10),
  ADD COLUMN IF NOT EXISTS supersedes_id UUID;

ALTER TABLE llm.moderation_decisions
  ADD CONSTRAINT moderation_decisions_severity_check
    CHECK (severity IS NULL OR severity IN ('BAJA', 'MEDIA', 'ALTA'));

ALTER TABLE llm.moderation_decisions
  ADD CONSTRAINT moderation_decisions_supersedes_fk
    FOREIGN KEY (supersedes_id) REFERENCES llm.moderation_decisions (id);

-- Reemplaza la constraint única simple de message_id (creada inline con UNIQUE en V30). Se busca por
-- columnas y no por el nombre autogenerado: si no existe, la migración falla en vez de ignorarlo en silencio.
DO $$
DECLARE
  uq_name text;
BEGIN
  SELECT c.conname INTO uq_name
    FROM pg_constraint c
    JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
   WHERE c.conrelid = 'llm.moderation_decisions'::regclass
     AND c.contype = 'u'
     AND array_length(c.conkey, 1) = 1
     AND a.attname = 'message_id';
  IF uq_name IS NULL THEN
    RAISE EXCEPTION 'No se encontró la unique de message_id en llm.moderation_decisions (creada en V30)';
  END IF;
  EXECUTE format('ALTER TABLE llm.moderation_decisions DROP CONSTRAINT %I', uq_name);
END
$$;

CREATE UNIQUE INDEX IF NOT EXISTS moderation_decisions_key_supersedes_uidx
  ON llm.moderation_decisions (message_id, supersedes_id) NULLS NOT DISTINCT;
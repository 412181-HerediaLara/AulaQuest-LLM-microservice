-- MOD-H02 · EP-08: Esquema de decisiones con severidad, reemplazo de PENDING (append-only) y columnas del plan B (E-7).
--
-- 1) severity: BAJA/MEDIA/ALTA, nullable. Las decisiones v1.1 no tienen severidad; NULL dice la verdad
--    ("se decidió antes de que existiera la severidad"). También es NULL en PENDING.
-- 2) supersedes_id: FK a la misma tabla. La decisión final que reemplaza a un PENDING es una fila
--    nueva que apunta a la anterior; nada se edita (append-only, H-8e).
-- 3) candidate_text y retention_until: columnas de evidencia que quedan VACÍAS en S1 (minimización de
--    datos, E-7). Preparadas para el plan B; no hace falta otra migración si se reactiva el circuito humano.
-- 4) Índice único compuesto (message_id, supersedes_id) NULLS NOT DISTINCT (Postgres 15+): impide dos
--    "primeras decisiones" con la misma clave de idempotencia y habilita el superseding.

ALTER TABLE llm.moderation_decisions
  ADD COLUMN IF NOT EXISTS severity VARCHAR(10),
  ADD COLUMN IF NOT EXISTS supersedes_id UUID,
  ADD COLUMN IF NOT EXISTS candidate_text TEXT,
  ADD COLUMN IF NOT EXISTS retention_until TIMESTAMPTZ;

ALTER TABLE llm.moderation_decisions
  ADD CONSTRAINT moderation_decisions_severity_check
    CHECK (severity IS NULL OR severity IN ('BAJA', 'MEDIA', 'ALTA'));

ALTER TABLE llm.moderation_decisions
  ADD CONSTRAINT moderation_decisions_supersedes_fk
    FOREIGN KEY (supersedes_id) REFERENCES llm.moderation_decisions (id);

-- Reemplaza la constraint única simple de message_id (creada inline con UNIQUE en V30).
ALTER TABLE llm.moderation_decisions DROP CONSTRAINT IF EXISTS moderation_decisions_message_id_key;

CREATE UNIQUE INDEX IF NOT EXISTS moderation_decisions_key_supersedes_uidx
  ON llm.moderation_decisions (message_id, supersedes_id) NULLS NOT DISTINCT;
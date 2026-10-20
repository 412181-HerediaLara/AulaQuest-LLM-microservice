-- MOD-H14 (respaldo sin IA): la posible autolesión se re-modera antes que el resto cuando vuelve la IA.
-- Aditiva: las filas existentes quedan con prioridad 0 y el orden entre ellas no cambia (enqueued_at).

ALTER TABLE llm.moderation_remoderation_queue ADD COLUMN priority SMALLINT NOT NULL DEFAULT 0;

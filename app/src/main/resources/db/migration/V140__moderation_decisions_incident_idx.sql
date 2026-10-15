-- EP-08 · contrato de moderación §5.3: la reversión de chat busca la decisión por su decision_id
-- público, que se guarda en incident_id. Sin índice cada reversión recorre la tabla append-only.
-- También lo aprovecha la purga de texto por incidente.
CREATE INDEX IF NOT EXISTS moderation_decisions_incident_idx
  ON llm.moderation_decisions (incident_id);

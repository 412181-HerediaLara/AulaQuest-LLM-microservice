-- Solo protege atribución física propia; conserva columnas y enum de V138 (#182).
-- GLOBAL/COURSE identifica la credencial utilizada, nunca selecciona una cuenta lógica.
ALTER TABLE llm.ai_call_log ADD CONSTRAINT gateway_physical_credential_pair CHECK (
  attempt_state = 'LEGACY'
  OR ((credential_id IS NULL AND credential_scope IS NULL)
    OR (credential_id IS NOT NULL AND credential_scope IS NOT NULL)));
CREATE FUNCTION llm.gateway_physical_credential_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.attempt_state <> 'LEGACY'
    AND ROW(NEW.credential_id, NEW.credential_scope) IS DISTINCT FROM ROW(OLD.credential_id, OLD.credential_scope) THEN
    RAISE EXCEPTION 'physical credential attribution is immutable';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_physical_credential_guard BEFORE UPDATE ON llm.ai_call_log
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_physical_credential_guard();

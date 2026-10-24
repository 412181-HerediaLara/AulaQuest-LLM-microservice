-- Corte automático de la key personal del docente (plan personal-key-mas-funciones, B9, decisión D5):
-- tras N fallas seguidas la key se suspende un rato, duplicando la espera hasta un máximo; un éxito o
-- el "Probar" del docente reinician la cuenta. El saldo agotado sigue como antes: se reabre al rotar
-- la key (otra revisión) o con la prueba.
--
-- Reutiliza llm.credential_economic_availability, que ya es compartida entre réplicas. Solo amplía el
-- CHECK del motivo y suma columnas con valor por defecto: las filas existentes no cambian.
ALTER TABLE llm.credential_economic_availability
  DROP CONSTRAINT credential_economic_availability_reason_check;
ALTER TABLE llm.credential_economic_availability
  ADD CONSTRAINT credential_economic_availability_reason_check
  CHECK (reason IN ('PROVIDER_ECONOMIC_QUOTA', 'REPEATED_FAILURES'));
ALTER TABLE llm.credential_economic_availability
  ADD COLUMN suspended_until TIMESTAMPTZ,
  ADD COLUMN consecutive_failures INTEGER NOT NULL DEFAULT 0 CHECK (consecutive_failures >= 0),
  ADD COLUMN backoff_minutes INTEGER NOT NULL DEFAULT 0 CHECK (backoff_minutes >= 0);

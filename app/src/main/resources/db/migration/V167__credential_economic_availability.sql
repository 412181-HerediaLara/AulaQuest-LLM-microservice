-- Aprobado en el plan G03: disponibilidad, no saldo ni un segundo ledger.
CREATE TABLE llm.credential_economic_availability (
  credential_id UUID NOT NULL REFERENCES llm.provider_credentials(id),
  configuration_revision VARCHAR(64) NOT NULL CHECK (configuration_revision ~ '^[a-f0-9]{64}$'),
  suspension_id UUID NOT NULL,
  state VARCHAR(16) NOT NULL CHECK (state IN ('SUSPENDED', 'AVAILABLE')),
  reason VARCHAR(32) NOT NULL CHECK (reason = 'PROVIDER_ECONOMIC_QUOTA'),
  observed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  reopened_at TIMESTAMPTZ,
  PRIMARY KEY (credential_id, configuration_revision)
);

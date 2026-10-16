-- HU 10110 ("Mis keys"): una key puede ser del docente que la cargó y usarse en cualquier curso
-- donde sea docente activo. El valor del enum va en su propia migración: Postgres no deja usar un
-- valor nuevo en la misma transacción en que se agrega.
ALTER TYPE llm.provider_credential_scope ADD VALUE IF NOT EXISTS 'USER';

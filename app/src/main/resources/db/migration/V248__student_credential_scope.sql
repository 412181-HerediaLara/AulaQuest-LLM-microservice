-- BYOK del asistente: el alumno carga su propia API key. Se agrega el alcance
-- STUDENT al enum de alcances de credencial. Va en su propia migración porque un
-- valor de enum nuevo no se puede usar en la misma transacción en que se agrega;
-- la V241 ya lo usa en el CHECK de la tabla.
ALTER TYPE llm.provider_credential_scope ADD VALUE IF NOT EXISTS 'STUDENT';

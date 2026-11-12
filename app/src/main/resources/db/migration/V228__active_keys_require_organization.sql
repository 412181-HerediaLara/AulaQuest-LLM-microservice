-- M3 (fase 1c): una key activa tiene siempre organización. Es la restricción final de "Organización de las
-- keys USER": `state <> 'ACTIVE' OR organization_id IS NOT NULL`, no un NOT NULL liso (C9), porque una key
-- personal que el docente todavía no asignó sigue existiendo sin organización mientras no esté activa.
--
-- ORDEN DE DESPLIEGUE: esta migración NO se despliega hasta verificar en el entorno que M1 (V226) corrió y que
-- PersonalCredentialOrganizationBackfill completó las keys USER sin activaciones (o que el docente las asignó).
-- Si queda alguna key USER activa sin organización, la migración aborta con un RAISE: correr el backfill o
-- asignar la organización y volver a desplegar. No se borra ni se modifica ninguna fila.

DO $$
DECLARE
  pending integer;
BEGIN
  SELECT count(*) INTO pending
    FROM llm.provider_credentials
   WHERE scope = 'USER' AND state = 'ACTIVE' AND organization_id IS NULL;
  IF pending > 0 THEN
    RAISE EXCEPTION 'V228: hay % keys USER activas sin organización: corré el backfill (PersonalCredentialOrganizationBackfill) o asigná la organización antes de desplegar', pending;
  END IF;
END $$;

ALTER TABLE llm.provider_credentials DROP CONSTRAINT provider_credentials_organization_chk;
ALTER TABLE llm.provider_credentials
  ADD CONSTRAINT provider_credentials_organization_chk CHECK (state <> 'ACTIVE' OR organization_id IS NOT NULL);

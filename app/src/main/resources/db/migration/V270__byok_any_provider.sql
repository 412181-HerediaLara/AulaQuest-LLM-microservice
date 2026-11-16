-- BYOK con cualquier proveedor: cada modelo que el ADMIN habilita para la key del alumno declara
-- como se retiene lo que se le envia (retention_class), si el ADMIN acepto usarlo en los niveles
-- ASISTIDO/AGENTE aunque su retencion no sea conocida, y como se prueba la key del alumno.
--
--  retention_class: FORCED_NO_STORE | NOT_VISIBLE_TO_OWNER | OWNER_VISIBLE_POSSIBLE | UNKNOWN.
--    NULL = sin declarar: el servicio la deriva del host (OpenAI api.openai.com es FORCED_NO_STORE;
--    cualquier otro es UNKNOWN).
--  accepted_for_assisted_levels: aceptacion explicita del ADMIN (con quien y cuando) para que una
--    clase UNKNOWN / OWNER_VISIBLE_POSSIBLE tambien atienda ASSISTED y AGENT; sin ella solo atiende
--    al tutor socratico.
--  probe_mode: MODELS (GET /models) o CHAT_1_TOKEN (una inferencia de 1 token) para los hosts sin
--    /models.
--
-- Las filas previas quedan sin declarar (NULL): siguen valiendo lo que valian, porque la retencion se
-- deriva del host. Compatible hacia atras: las claves ya guardadas conservan su proveedor ('openai',
-- 'gemini'); el identificador de un proveedor nuevo se deriva del host y cabe en provider VARCHAR(32).

ALTER TABLE llm.byok_enabled_model
  ADD COLUMN retention_class VARCHAR(24),
  ADD COLUMN accepted_for_assisted_levels BOOLEAN NOT NULL DEFAULT false,
  ADD COLUMN accepted_by UUID,
  ADD COLUMN accepted_at TIMESTAMPTZ,
  ADD COLUMN probe_mode VARCHAR(16) NOT NULL DEFAULT 'MODELS';

ALTER TABLE llm.byok_enabled_model
  ADD CONSTRAINT byok_enabled_model_retention_chk CHECK (retention_class IS NULL OR retention_class IN
    ('FORCED_NO_STORE', 'NOT_VISIBLE_TO_OWNER', 'OWNER_VISIBLE_POSSIBLE', 'UNKNOWN')),
  ADD CONSTRAINT byok_enabled_model_probe_chk CHECK (probe_mode IN ('MODELS', 'CHAT_1_TOKEN')),
  ADD CONSTRAINT byok_enabled_model_acceptance_chk CHECK (
    NOT accepted_for_assisted_levels OR (accepted_by IS NOT NULL AND accepted_at IS NOT NULL));


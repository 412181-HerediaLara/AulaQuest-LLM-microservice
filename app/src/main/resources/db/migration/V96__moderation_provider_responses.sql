-- V96__moderation_provider_responses.sql
-- MOD-H10b (EP-08): cache de las respuestas crudas de los proveedores de moderacion sobre los textos del
-- corpus. Diseno aprobado por Disca el 2026-10-11.
--   content_hash         SHA-256 del texto exacto que recibe el proveedor (candidato y contexto, tal como
--                        lo arma ClassifierInput.render): cambiar el formato cambia la clave.
--   provider, model      quien respondio y con que modelo.
--   config_fingerprint   huella de lo que condiciona la respuesta (para el safeguard: politica, modelo y
--                        parametros, GroqSafeguardAdapter.fingerprint; para omni: el modelo configurado).
-- Se guarda lo que dijo el proveedor (score, marcado, categoria), nunca el texto ni la severidad: la politica
-- se aplica despues en memoria, asi que cambiar una etiqueta o la politica no cuesta ninguna llamada.
-- Append-only: una respuesta guardada no se pisa; si cambia el modelo, la configuracion o el formato del texto,
-- es otra fila. Una llamada fallida (429, proveedor caido) no se guarda.
-- Solo entran textos del corpus de ejemplo (calibracion y golden), nunca mensajes de alumnos. La tabla no
-- distingue el set: que el calibrador no vea el golden lo garantiza el codigo, no este esquema.
-- Con omni-moderation-latest el proveedor puede cambiar lo que hay detras del nombre sin avisar: created_at
-- permite mostrar la antiguedad de cada respuesta.

CREATE TABLE llm.moderation_provider_responses (
  content_hash CHAR(64) NOT NULL CHECK (content_hash ~ '^[0-9a-f]{64}$'),
  provider VARCHAR(40) NOT NULL CHECK (length(btrim(provider)) > 0),
  model VARCHAR(80) NOT NULL CHECK (length(btrim(model)) > 0),
  config_fingerprint VARCHAR(64) NOT NULL CHECK (length(btrim(config_fingerprint)) > 0),
  score DOUBLE PRECISION NOT NULL CHECK (score BETWEEN 0 AND 1),
  flagged BOOLEAN NOT NULL,
  category VARCHAR(40) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (content_hash, provider, model, config_fingerprint)
);

CREATE TRIGGER moderation_provider_responses_append_only
  BEFORE UPDATE OR DELETE ON llm.moderation_provider_responses
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();

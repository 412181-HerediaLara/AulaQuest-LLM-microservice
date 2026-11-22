-- Evaluador sostenible (P6): efecto demostrable de una calibración.
-- Cada calibración de curso evalúa los mismos casos con el paquete docente y sin él. La respuesta
-- "sin" (solo la rúbrica base y sus anclas) depende únicamente de la entrada: rúbrica, caso, equipo,
-- perfil de inferencia y versión del prompt base. Se guarda por el hash de esa entrada para que otra
-- corrida con la misma entrada la reutilice en vez de llamar de nuevo al proveedor.
-- Guarda solo notas por dimensión: nunca la conversación ni el prompt.
-- Sigue la convención de organización del servicio (V221/V298): organization_id obligatorio.
-- El efecto de cada corrida (con, sin, diferencia, veredicto) va en inference_policy.effect, sin DDL.
-- Número definitivo V308 (reparto del plan de ejecución del evaluador sostenible).

CREATE TABLE llm.calibration_effect_baselines (
  organization_id UUID        NOT NULL,
  input_hash      TEXT        NOT NULL CHECK (input_hash ~ '^[0-9a-f]{64}$'),
  -- Notas por dimensión del caso sin paquete: {"AUTONOMY": 60, ...}
  scores          JSONB       NOT NULL CHECK (jsonb_typeof(scores) = 'object' AND scores <> '{}'::jsonb),
  -- El equipo declaró duda en algún punto del caso: no cuenta en la comparación.
  doubtful        BOOLEAN     NOT NULL DEFAULT FALSE,
  source_run_id   UUID,
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (organization_id, input_hash)
);

COMMENT ON TABLE llm.calibration_effect_baselines IS
  'Notas del evaluador sin el paquete docente, por hash de la entrada, reutilizables entre calibraciones.';

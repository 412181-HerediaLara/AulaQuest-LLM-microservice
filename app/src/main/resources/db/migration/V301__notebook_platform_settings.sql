-- Cuaderno del alumno: lo que fija el ADMIN para toda la organización (aprobado
-- por Lucas el 2026-11-20). Lo que rige en un curso sin valores propios del
-- docente, el día y la hora en que vuelven a cero las preguntas, los techos que
-- un docente no puede pasar y el precio fijo por pregunta en créditos. Sin fila
-- rigen llm.agent.notebook.* del servicio. Solo una tabla nueva: no cambia
-- ninguna existente. El apagado técnico LLM_NOTEBOOK_ENABLED sigue aparte.

CREATE TABLE llm.notebook_platform_settings (
  organization_id     UUID        PRIMARY KEY,
  notebook_enabled    BOOLEAN     NOT NULL,
  student_key_enabled BOOLEAN     NOT NULL,
  interaction_period  VARCHAR(8)  NOT NULL CHECK (interaction_period IN ('DAILY', 'WEEKLY', 'MONTHLY')),
  -- WEEKLY: 1..7 (lunes = 1); MONTHLY: 1..28 o 0 = último día; DAILY: NULL.
  reset_day           SMALLINT,
  reset_hour          SMALLINT    NOT NULL CHECK (reset_hour BETWEEN 0 AND 23),
  reset_minute        SMALLINT    NOT NULL CHECK (reset_minute BETWEEN 0 AND 59),
  interaction_limit   INT         NOT NULL CHECK (interaction_limit > 0),
  max_files           INT         NOT NULL CHECK (max_files > 0),
  max_file_bytes      BIGINT      NOT NULL CHECK (max_file_bytes > 0),
  price_credits       BIGINT      NOT NULL CHECK (price_credits >= 0),
  ceiling_daily       INT         NOT NULL CHECK (ceiling_daily > 0),
  ceiling_weekly      INT         NOT NULL CHECK (ceiling_weekly > 0),
  ceiling_monthly     INT         NOT NULL CHECK (ceiling_monthly > 0),
  ceiling_max_files   INT         NOT NULL,
  ceiling_file_bytes  BIGINT      NOT NULL,
  updated_by          UUID        NOT NULL,
  updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT notebook_platform_files_chk CHECK (ceiling_max_files >= max_files),
  -- El techo queda por debajo del multipart (25 MB).
  CONSTRAINT notebook_platform_bytes_chk
    CHECK (ceiling_file_bytes >= max_file_bytes AND ceiling_file_bytes <= 26214400),
  CONSTRAINT notebook_platform_reset_day_chk CHECK (
       (interaction_period = 'DAILY' AND reset_day IS NULL)
    OR (interaction_period = 'WEEKLY' AND reset_day BETWEEN 1 AND 7)
    OR (interaction_period = 'MONTHLY' AND reset_day BETWEEN 0 AND 28))
);

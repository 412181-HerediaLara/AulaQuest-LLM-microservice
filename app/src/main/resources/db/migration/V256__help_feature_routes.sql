-- V256: ruta de la pantalla que describe cada guía del Centro de ayuda.
-- Sin FK a help_manuals: un manual nuevo reemplaza al anterior y borra sus fragmentos.
CREATE TABLE llm.help_feature_routes (
  id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  audience       VARCHAR(24)  NOT NULL,            -- STUDENT | PROFESSOR | GESTOR | ADMIN
  title_key      VARCHAR(300) NOT NULL,            -- título normalizado de la guía
  feature_title  VARCHAR(300) NOT NULL,            -- título tal como se cargó, para mostrarlo
  feature_number VARCHAR(16)  NOT NULL,            -- número al cargar; solo informativo
  route          VARCHAR(200) NOT NULL CHECK (route ~ '^/[A-Za-z0-9._~/-]*$' AND route NOT LIKE '%//%' AND route !~ '(^|/)\.\.(/|$)'),
  updated_by     UUID         NOT NULL,
  updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
  CONSTRAINT help_feature_routes_uk UNIQUE (audience, title_key)
);

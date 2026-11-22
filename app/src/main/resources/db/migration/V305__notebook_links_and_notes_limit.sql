-- Cuaderno del alumno: tope de links, videos y notas propios por alumno
-- (aprobado por Lucas el 2026-11-21). Hasta ahora solo lo fijaba el servicio
-- (llm.agent.notebook.max-own-sources, 10). El ADMIN lo fija para la
-- organización con su techo para los docentes (V303) y el docente, con su key,
-- para el curso (V304). Los archivos siguen contando aparte (max_files).
-- El DEFAULT 10 deja igual a una organización que ya guardó su configuración;
-- en el curso NULL toma lo de la organización.

ALTER TABLE llm.notebook_platform_settings
  ADD COLUMN max_links_and_notes INT NOT NULL DEFAULT 10 CHECK (max_links_and_notes > 0),
  ADD COLUMN ceiling_links_and_notes INT NOT NULL DEFAULT 10,
  ADD CONSTRAINT notebook_platform_links_chk CHECK (ceiling_links_and_notes >= max_links_and_notes);

ALTER TABLE llm.notebook_course_settings
  ADD COLUMN max_links_and_notes INT CHECK (max_links_and_notes > 0);

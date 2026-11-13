-- Qué hizo el filtro de salida del asistente con la respuesta de un paso:
-- NONE (llegó sin cambios), TRIMMED (se enmascaró código) o SOLUTION_HIDDEN
-- (se reemplazó por filtrar la solución esperada). Permite armar el perfil de
-- uso de IA del alumno. Nullable: los pasos anteriores no tienen el dato.
ALTER TABLE llm.assistant_step ADD COLUMN guard_action VARCHAR(16);

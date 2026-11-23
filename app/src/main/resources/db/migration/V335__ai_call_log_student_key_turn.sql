-- V335__ai_call_log_student_key_turn.sql
-- Marca las llamadas auxiliares (embedding, clasificador, revisión) de un turno
-- del cuaderno que responde con la key del alumno: salen por la key de la
-- plataforma pero no son consumo del curso. Una columna nueva con valor por
-- defecto; las filas existentes quedan en FALSE.
ALTER TABLE llm.ai_call_log
  ADD COLUMN student_key_turn BOOLEAN NOT NULL DEFAULT FALSE;

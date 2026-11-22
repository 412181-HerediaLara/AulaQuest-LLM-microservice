-- V306: retira la oferta de calibración institucional a cursos. La tabla de adopción
-- por curso (V208, organización en V221) deja de tener escritores y lectores: el
-- golden set de plataforma y la calibración institucional de admin no se tocan.
-- Sin FKs entrantes ni vistas que la referencien; sus índices caen con la tabla.
DROP TABLE IF EXISTS llm.course_institutional_adoption;

-- Las skills sembradas en V42 con enabled_by_default = true se aplicaban a todo curso sin fila
-- explícita en course_evaluator_skills (coalesce(c.is_active, s.enabled_by_default)). Con
-- llm.evaluation.skills.enabled=true entrarían en el prompt de cada evaluación de conversación
-- y cambiarían las notas sin que ningún docente las haya elegido. Desde acá solo gobiernan las
-- skills que el docente activa de forma explícita. Las filas explícitas de los cursos no se tocan.
UPDATE llm.evaluator_skills
   SET enabled_by_default = false
 WHERE skill_key IN ('code_quality', 'test_runner')
   AND enabled_by_default = true;

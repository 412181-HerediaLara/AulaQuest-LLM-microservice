-- Cohorte que usa el Workbench de llm-service (WorkbenchCalibrationSeed, courseCohorteId por defecto).
-- Sin esta matrícula, el login como Profesor recibía 403 "El actor no pertenece a la cohorte"
-- al calibrar sobre el curso sembrado por el Workbench.
INSERT INTO course_cohort (id, course_id, name, status) VALUES
    ('22222222-2222-2222-2222-222222222222', '00000000-0000-4000-8000-000000000101', 'Workbench', 'ACTIVE')
ON CONFLICT (id) DO NOTHING;

INSERT INTO cohort_membership (cohort_id, user_id, role_code) VALUES
    ('22222222-2222-2222-2222-222222222222', '00000000-0000-4000-8000-000000000002', 'PROFESSOR'),
    ('22222222-2222-2222-2222-222222222222', '00000000-0000-4000-8000-000000000003', 'GESTOR'),
    ('22222222-2222-2222-2222-222222222222', '00000000-0000-4000-8000-000000000004', 'PROFESSOR_READ_ONLY')
ON CONFLICT (cohort_id, user_id) DO NOTHING;

-- El Workbench sirve para calibrar cursos: el Profesor de laboratorio es docente de TODAS las
-- cohortes sembradas, para poder calibrar cualquier curso que aparezca en el selector.
INSERT INTO cohort_membership (cohort_id, user_id, role_code)
SELECT cc.id, '00000000-0000-4000-8000-000000000002', 'PROFESSOR'
FROM course_cohort cc
ON CONFLICT (cohort_id, user_id) DO NOTHING;

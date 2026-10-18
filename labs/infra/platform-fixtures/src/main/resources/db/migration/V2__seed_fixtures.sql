-- Seed idempotente con UUID estables. Cada INSERT usa ON CONFLICT DO NOTHING
-- para que re-ejecutarlo sobre datos existentes no duplique ni altere filas.
-- Sin secretos: las credenciales M2M viven en configuración (fixtures.m2m.clients).

INSERT INTO fixture_role (code, description) VALUES
    ('ADMIN_PLATFORM', 'Administrador de plataforma'),
    ('PROFESSOR', 'Profesor'),
    ('GESTOR_ACADEMICO', 'Gestor académico'),
    ('PROFESSOR_READ_ONLY', 'Profesor de solo lectura (pruebas)')
ON CONFLICT (code) DO NOTHING;

INSERT INTO cohort_role (code, description) VALUES
    ('GESTOR', 'Gestor académico de la cohorte (lectura y escritura)'),
    ('PROFESSOR', 'Docente de la cohorte (lectura y escritura)'),
    ('PROFESSOR_READ_ONLY', 'Docente de solo lectura de la cohorte')
ON CONFLICT (code) DO NOTHING;

INSERT INTO fixture_user (id, username, display_name, active) VALUES
    ('00000000-0000-4000-8000-000000000001', 'admin.plataforma', 'Admin de plataforma', TRUE),
    ('00000000-0000-4000-8000-000000000002', 'profesor.lab', 'Profesor de laboratorio', TRUE),
    ('00000000-0000-4000-8000-000000000003', 'gestor.academico', 'Gestor académico', TRUE),
    ('00000000-0000-4000-8000-000000000004', 'profesor.lectura', 'Profesor solo lectura', TRUE)
ON CONFLICT (id) DO NOTHING;

INSERT INTO fixture_user_role (user_id, role_code) VALUES
    ('00000000-0000-4000-8000-000000000001', 'ADMIN_PLATFORM'),
    ('00000000-0000-4000-8000-000000000002', 'PROFESSOR'),
    ('00000000-0000-4000-8000-000000000003', 'GESTOR_ACADEMICO'),
    ('00000000-0000-4000-8000-000000000004', 'PROFESSOR_READ_ONLY')
ON CONFLICT (user_id, role_code) DO NOTHING;

INSERT INTO lab_session (id, user_id, label, created_at) VALUES
    ('00000000-0000-4000-8000-000000000301', '00000000-0000-4000-8000-000000000001', 'sesión inicial admin', TIMESTAMPTZ '2026-01-01 00:00:00+00'),
    ('00000000-0000-4000-8000-000000000302', '00000000-0000-4000-8000-000000000002', 'sesión inicial profesor', TIMESTAMPTZ '2026-01-01 00:00:00+00'),
    ('00000000-0000-4000-8000-000000000303', '00000000-0000-4000-8000-000000000003', 'sesión inicial gestor', TIMESTAMPTZ '2026-01-01 00:00:00+00'),
    ('00000000-0000-4000-8000-000000000304', '00000000-0000-4000-8000-000000000004', 'sesión inicial solo lectura', TIMESTAMPTZ '2026-01-01 00:00:00+00')
ON CONFLICT (id) DO NOTHING;

INSERT INTO course (id, code, name) VALUES
    ('00000000-0000-4000-8000-000000000101', 'PRG1', 'Programación I'),
    ('00000000-0000-4000-8000-000000000102', 'BDD', 'Bases de datos')
ON CONFLICT (id) DO NOTHING;

INSERT INTO course_cohort (id, course_id, name, status) VALUES
    ('00000000-0000-4000-8000-000000000201', '00000000-0000-4000-8000-000000000101', '2026-1', 'ACTIVE'),
    ('00000000-0000-4000-8000-000000000202', '00000000-0000-4000-8000-000000000101', '2026-2', 'ACTIVE'),
    ('00000000-0000-4000-8000-000000000203', '00000000-0000-4000-8000-000000000102', '2025-2', 'CLOSED')
ON CONFLICT (id) DO NOTHING;

INSERT INTO cohort_membership (cohort_id, user_id, role_code) VALUES
    ('00000000-0000-4000-8000-000000000201', '00000000-0000-4000-8000-000000000002', 'PROFESSOR'),
    ('00000000-0000-4000-8000-000000000201', '00000000-0000-4000-8000-000000000003', 'GESTOR'),
    ('00000000-0000-4000-8000-000000000202', '00000000-0000-4000-8000-000000000003', 'GESTOR'),
    ('00000000-0000-4000-8000-000000000203', '00000000-0000-4000-8000-000000000003', 'GESTOR'),
    ('00000000-0000-4000-8000-000000000201', '00000000-0000-4000-8000-000000000004', 'PROFESSOR_READ_ONLY')
ON CONFLICT (cohort_id, user_id) DO NOTHING;

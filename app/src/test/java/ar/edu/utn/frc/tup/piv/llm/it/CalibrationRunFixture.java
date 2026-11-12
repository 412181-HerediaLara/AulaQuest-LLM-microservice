package ar.edu.utn.frc.tup.piv.llm.it;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Corrida de calibración mínima para los IT de repositorio que solo necesitan un
 * {@code calibration_run_id} válido por FK (snapshots, reemplazos, activaciones).
 *
 * <p>Crea una rúbrica y un golden set publicados propios del curso. Quien la usa borra la corrida
 * en su cleanup, después de las filas que la referencian; la rúbrica y el golden set quedan,
 * porque el trigger {@code prevent_published_version_mutation} (V2) hace inmutables las versiones
 * publicadas y sus familias.
 */
final class CalibrationRunFixture {

  private CalibrationRunFixture() {
  }

  /**
   * @param jdbc acceso a la base del IT
   * @param course curso/cohorte de la corrida
   * @param state estado terminal de la corrida ({@code PASSED} o {@code FAILED})
   * @param deployment despliegue evaluador de la corrida
   * @param actor docente que la crea
   * @return id de la corrida creada
   */
  static UUID insert(JdbcTemplate jdbc, UUID course, String state, UUID deployment, UUID actor) {
    UUID rubricFamily = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')", rubricFamily, course, "RF-" + rubricFamily, actor);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
        + " created_by_user_id, published_at, name) values (?,?,1,'PUBLISHED',?, now(), ?)",
        rubric, rubricFamily, actor, "R-" + rubric);
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name,"
        + " created_by_user_id, organization_id) values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamily, course, "GF-" + goldenFamily, actor);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state,"
        + " created_by_user_id, published_at) values (?,?,1,'PUBLISHED',?, now())",
        golden, goldenFamily, actor);
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id,"
        + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
        + " finished_at) values (?,?,?,?,?,cast(? as llm.calibration_state), 'MANUAL', ?, now())",
        run, course, rubric, golden, deployment, state, actor);
    return run;
  }
}

package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Cambiar las skills activas de un curso expira su calibración vigente, contra
 * Postgres real; dejar el mismo conjunto no la toca. */
class EvaluatorSkillsCalibrationExpiryIT extends AbstractIntegrationIT {

  /** Conjunto activo explícito del curso. Desde V305 las skills sembradas dejaron de ser
   * activas por defecto (enabled_by_default=false), así que un curso sin filas no tiene ninguna
   * skill activa: el conjunto se fija con un PUT explícito antes de calibrar. */
  private static final String ACTIVE_SET = "[\"student_autonomy\"]";

  /** Cambiar el conjunto no expira la vigente: avisa que hay que recalibrar y la vigente
   * sigue gobernando con las versiones de su foto. */
  @Test
  void changingTheActiveSkillsWarnsRecalibrationAndKeepsTheActiveCalibration() throws Exception {
    UUID course = UUID.randomUUID();
    UUID runId = seedActiveCalibration(course);

    mvc.perform(
            asTeacher(put("/api/llm/courses/" + course + "/evaluator-skills"), course)
                .content("{\"active_skill_keys\":[\"student_autonomy\",\"architecture_linter\"]}"))
        .andExpect(status().isOk())
        .andExpect(header().string("X-Recalibration-Required", "true"));

    assertThat(stateOf(runId)).isEqualTo("PASSED");
    assertThat(expirationReasonOf(runId)).isNull();
  }

  @Test
  void sendingTheSameActiveSetKeepsTheCalibration() throws Exception {
    UUID course = UUID.randomUUID();
    putSkills(course, ACTIVE_SET);
    UUID runId = seedActiveCalibration(course);

    putSkills(course, ACTIVE_SET);

    assertThat(stateOf(runId)).isEqualTo("PASSED");
    assertThat(expirationReasonOf(runId)).isNull();
  }

  @Test
  void aCourseWithoutActiveCalibrationJustSavesTheSkills() throws Exception {
    UUID course = UUID.randomUUID();
    UUID otherCourse = UUID.randomUUID();
    UUID otherRun = seedActiveCalibration(otherCourse);

    putSkills(course, "[\"architecture_linter\"]");

    assertThat(stateOf(otherRun)).isEqualTo("PASSED");
  }

  private void putSkills(UUID course, String keys) throws Exception {
    mvc.perform(
            asTeacher(put("/api/llm/courses/" + course + "/evaluator-skills"), course)
                .content("{\"active_skill_keys\":" + keys + "}"))
        .andExpect(status().isOk());
  }

  private String stateOf(UUID runId) {
    return jdbc.queryForObject(
        "select state::text from llm.calibration_runs where id = ?", String.class, runId);
  }

  private String expirationReasonOf(UUID runId) {
    return jdbc.queryForObject(
        "select expiration_reason from llm.calibration_runs where id = ?", String.class, runId);
  }

  /** Deja al curso con una corrida PASSED activa; devuelve su id. */
  private UUID seedActiveCalibration(UUID courseId) {
    UUID adapterId = UUID.randomUUID();
    UUID depId = UUID.randomUUID();
    UUID rubricFamilyId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenFamilyId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapterId, "skills-" + adapterId, TEACHER);
    jdbc.update(
        "insert into llm.model_deployments (id, adapter_id, model_id, model_version,"
            + " provider_key) values (?, ?, 'skills-model', 'v1', 'fake')",
        depId, adapterId);
    jdbc.update(
        "insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamilyId, "skills-rubric-" + rubricFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state,"
            + " created_by_user_id, name, published_at) values (?,?,1,'PUBLISHED',?,?,now())",
        rubricId, rubricFamilyId, TEACHER, "Skills rubric");
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, 1, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamilyId, "skills-golden-" + goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state,"
            + " created_by_user_id, published_at) values (?,?,1,'PUBLISHED',?,now())",
        goldenId, goldenFamilyId, TEACHER);
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
            + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
            + " finished_at) values (?,?,?,?,?,'PASSED','MANUAL',?,now())",
        runId, courseId, rubricId, goldenId, depId, TEACHER);
    jdbc.update(
        "insert into llm.active_calibrations (course_id, calibration_run_id,"
            + " activated_by_user_id) values (?,?,?)",
        courseId, runId, TEACHER);
    return runId;
  }
}

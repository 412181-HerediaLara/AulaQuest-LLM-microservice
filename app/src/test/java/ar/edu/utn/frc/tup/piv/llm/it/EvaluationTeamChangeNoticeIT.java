package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AssignmentWarning;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseModelAssignmentService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelAssignmentService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Cambiar el segundo evaluador o el árbitro no suspende la calibración: avisa, por el canal de avisos de
 * calibración (el outbox de {@code llm.events}), a los cursos con calibración vigente que usan ese modelo. */
class EvaluationTeamChangeNoticeIT extends AbstractIntegrationIT {
  @Autowired private ModelAssignmentService global;
  @Autowired private CourseModelAssignmentService courses;

  @BeforeEach
  void clean() {
    jdbc.update("DELETE FROM llm.event_outbox WHERE event_type = 'CALIBRATION_TEAM_CHANGED'");
  }

  // Las asignaciones globales de B y del árbitro no pueden quedar para los demás ITs: con ellas una
  // calibración cualquiera correría con el equipo completo.
  @AfterEach
  void restoreTheGlobalTeamAssignments() {
    jdbc.update("DELETE FROM llm.function_model_config WHERE function IN ('evaluator_b', 'evaluator_arbiter')");
    jdbc.update("DELETE FROM llm.event_outbox WHERE event_type = 'CALIBRATION_TEAM_CHANGED'");
  }

  private static CallerIdentity admin() {
    return new CallerIdentity("admin", UUID.randomUUID(), null, null);
  }

  private UUID deployment(String modelId) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state, state) values (?, ?, 'fake', '1', ?, 'v1',"
        + " '{}'::jsonb, 'CANDIDATE', 'ENABLED')", id, FAKE_CREDENTIAL, modelId);
    return id;
  }

  private UUID calibratedCourse() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID family = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, ?)", family, course, "RF-" + family, TEACHER, TestOrganization.ID);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind,"
        + " created_by_user_id) values (?, ?, 1, 'Rúbrica', 'MODULAR_CUSTOM', ?)", rubric, family, TEACHER);
    jdbc.update("insert into llm.rubric_custom_dimensions (rubric_version_id, dimension_key, label, criterion,"
        + " weight, anchors) values (?, 'design', 'Diseño', 'criterio', 100, '{}'::jsonb)", rubric);
    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", rubric);
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, ?)", goldenFamily, course, "GF-" + goldenFamily, TEACHER,
        TestOrganization.ID);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())", golden, goldenFamily, TEACHER);
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at)"
        + " values (?, ?, ?, ?, ?, 'PASSED', 'MANUAL', ?, now())",
        run, course, rubric, golden, fakeDeployment("evaluator"), TEACHER);
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id)"
        + " values (?, ?, ?)", course, run, TEACHER);
    return course;
  }

  private List<JsonNode> notices() {
    return jdbc.queryForList("select payload::text from llm.event_outbox where event_type = 'CALIBRATION_TEAM_CHANGED'",
        String.class).stream().map(this::parse).toList();
  }

  private JsonNode parse(String payload) {
    try {
      return json.readTree(payload);
    } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
      throw new IllegalStateException(failure);
    }
  }

  @Test
  void aGlobalChangeOfBNotifiesOnlyTheCalibratedCoursesThatFollowTheGlobalAndTheCalibrationStaysActive() {
    UUID following = calibratedCourse();
    UUID withOwnB = calibratedCourse();
    UUID withoutCalibration = UUID.randomUUID();
    ownCourse(withoutCalibration);
    jdbc.update("insert into llm.course_function_model_config (course_cohort_id, function, model_deployment_id,"
        + " activation_state, updated_by_user_id) values (?, 'evaluator_b', ?, 'ACTIVE', ?)", withOwnB,
        deployment("fake-evaluator"), TEACHER);

    var outcome = global.replaceSingle(ModelFunction.EVALUATOR_B, deployment("fake-evaluator"), admin());

    // El evaluador global (fake-evaluator-v1) y este B son de la misma línea: advierte sin bloquear.
    assertThat(outcome.warning().code()).isEqualTo(AssignmentWarning.SAME_FAMILY);
    assertThat(notices()).filteredOn(payload -> payload.get("course_id").asText().equals(following.toString()))
        .singleElement().satisfies(payload -> {
          assertThat(payload.get("function").asText()).isEqualTo("EVALUATOR_B");
          assertThat(payload.get("challenge_ids").isArray()).isTrue();
        });
    assertThat(notices()).extracting(payload -> payload.get("course_id").asText())
        .doesNotContain(withOwnB.toString(), withoutCalibration.toString());
    // No suspende: la calibración sigue vigente.
    assertThat(jdbc.queryForObject("select count(*) from llm.active_calibrations where course_id = ?",
        Integer.class, following)).isEqualTo(1);
  }

  @Test
  void theChallengesOfTheCourseTravelInTheNoticeSoTheirTeachersAreToldToo() {
    UUID course = calibratedCourse();
    UUID challenge = UUID.randomUUID();
    UUID run = jdbc.queryForObject("select calibration_run_id from llm.active_calibrations where course_id = ?",
        UUID.class, course);
    jdbc.update("insert into llm.challenge_calibration_assignments (challenge_id, course_id, calibration_run_id)"
        + " values (?, ?, ?)", challenge, course, run);
    // Otro desafío, calibrado por otro docente: también tiene que enterarse.
    UUID otherTeacher = UUID.randomUUID();
    UUID otherChallenge = UUID.randomUUID();
    UUID otherRun = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at)"
        + " select ?, course_id, rubric_version_id, golden_set_version_id, model_deployment_id, state, reason, ?,"
        + " finished_at from llm.calibration_runs where id = ?", otherRun, otherTeacher, run);
    jdbc.update("insert into llm.challenge_calibration_assignments (challenge_id, course_id, calibration_run_id)"
        + " values (?, ?, ?)", otherChallenge, course, otherRun);

    global.replaceSingle(ModelFunction.EVALUATOR_ARBITER, deployment("qwen3.8-flash"), admin());

    var forCourse = notices().stream().filter(payload -> payload.get("course_id").asText().equals(course.toString()))
        .toList();
    assertThat(forCourse).singleElement().satisfies(payload -> {
      assertThat(payload.get("function").asText()).isEqualTo("EVALUATOR_ARBITER");
      assertThat(payload.get("challenge_ids")).extracting(JsonNode::asText)
          .containsExactlyInAnyOrder(challenge.toString(), otherChallenge.toString());
      assertThat(payload.get("teacher_ids")).extracting(JsonNode::asText)
          .containsExactlyInAnyOrder(TEACHER.toString(), otherTeacher.toString());
    });
  }

  @Test
  void aCourseThatPersonalizesItsBNotifiesItsTeachersAndAWarningTravelsWhenTheFamilyIsTheSame() {
    UUID course = calibratedCourse();
    // El evaluador principal del curso es gpt-6-luna: un segundo evaluador de la misma línea advierte.
    UUID principal = deployment("gpt-6-luna");
    jdbc.update("insert into llm.course_function_model_config (course_cohort_id, function, model_deployment_id,"
        + " activation_state, updated_by_user_id) values (?, 'evaluator', ?, 'ACTIVE', ?)", course, principal,
        TEACHER);

    var sameFamily = courses.assignChecked(course, ModelFunction.EVALUATOR_B,
        List.of(deployment("gpt-oss-120b")), TEACHER);
    var otherFamily = courses.assignChecked(course, ModelFunction.EVALUATOR_B,
        List.of(deployment("qwen3.8-flash")), TEACHER);

    assertThat(sameFamily.warning()).isNotNull();
    assertThat(sameFamily.warning().code()).isEqualTo(AssignmentWarning.SAME_FAMILY);
    assertThat(otherFamily.warning()).isNull();
    assertThat(notices()).hasSize(2).allSatisfy(payload ->
        assertThat(payload.get("course_id").asText()).isEqualTo(course.toString()));
  }

  @Test
  void aCourseWithoutCalibrationIsNotNotifiedWhenItChangesItsTeam() {
    UUID course = UUID.randomUUID();
    ownCourse(course);

    courses.assignChecked(course, ModelFunction.EVALUATOR_ARBITER, List.of(deployment("qwen3.8-flash")), TEACHER);

    assertThat(notices()).isEmpty();
  }
}

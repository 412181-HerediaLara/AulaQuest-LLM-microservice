package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Con la rúbrica desde calibración encendida, el curso calibrado evalúa con su
 * rúbrica y el que no tiene calibración vigente, con la institucional: nadie
 * queda sin nota. */
@TestPropertySource(properties = "llm.evaluation.rubric-from-calibration.enabled=true")
class EvaluationRubricFallbackIT extends AbstractIntegrationIT {

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private CalibrationExpirationService expirations;
  @Autowired private PlatformTransactionManager transactionManager;

  private UUID institutional;

  @BeforeEach
  void teacherRubricsAreModular() {
    institutional = (UUID) ReflectionTestUtils.getField(evaluation, "rubricVersionId");
    // La rúbrica del docente de estas pruebas es modular; ese flag está apagado por defecto.
    ReflectionTestUtils.setField(evaluation, "modularRubricsEnabled", true);
  }

  @AfterEach
  void restoreModularFlag() {
    ReflectionTestUtils.setField(evaluation, "modularRubricsEnabled", false);
  }

  @Test
  void aCalibratedCourseIsGradedWithTheTeacherRubric() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID teacherRubric = calibrate(course).rubric();

    assertThat(gradedRubric(course)).isEqualTo(teacherRubric);
  }

  @Test
  void aCourseWithoutCalibrationIsGradedWithTheInstitutionalRubric() {
    UUID course = UUID.randomUUID();
    ownCourse(course);

    assertThat(gradedRubric(course)).isEqualTo(institutional);
    assertThat(deferredRows(course)).isZero();
  }

  @Test
  void anExpiredCalibrationFallsBackToTheInstitutionalRubric() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    Calibrated calibrated = calibrate(course);

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(status -> expirations.expireByRubric(calibrated.family()));

    assertThat(gradedRubric(course)).isEqualTo(institutional);
  }

  @Test
  void aModularCalibrationWithTheModularFlagOffFallsBackToTheInstitutionalRubric() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    calibrate(course);
    ReflectionTestUtils.setField(evaluation, "modularRubricsEnabled", false);

    assertThat(gradedRubric(course)).isEqualTo(institutional);
    assertThat(deferredRows(course)).isZero();
  }

  private UUID gradedRubric(UUID course) {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "cómo recorro un árbol");
    var attempt = new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), null, transcript);
    evaluation.evaluate(attempt);
    return jdbc.queryForObject("select rubric_version_id from llm.published_evaluations where attempt_id = ?",
        UUID.class, attempt.attemptId());
  }

  private int deferredRows(UUID course) {
    Integer rows = jdbc.queryForObject(
        "select count(*) from llm.deferred_evaluations where course_cohort_id = ?"
            + " and state <> 'COMPLETED'", Integer.class, course);
    return rows == null ? 0 : rows;
  }

  private Calibrated calibrate(UUID course) {
    UUID family = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')", family, course, "RF-" + family, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind,"
        + " created_by_user_id) values (?, ?, 1, 'Rúbrica del docente', 'MODULAR_CUSTOM', ?)",
        rubric, family, TEACHER);
    jdbc.update("insert into llm.rubric_custom_dimensions (rubric_version_id, dimension_key, label, criterion,"
        + " weight, anchors) values (?, 'design', 'Diseño', 'criterio de diseño', 60, '{}'::jsonb),"
        + " (?, 'tests', 'Testing', 'criterio de testing', 40, '{}'::jsonb)", rubric, rubric);
    // Publicada recién con sus dimensiones: el trigger no deja cambiarlas después.
    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", rubric);
    UUID run = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at)"
        + " values (?, ?, ?, ?, ?, 'PASSED', 'MANUAL', ?, now())",
        run, course, rubric, goldenSetVersion(course), fakeDeployment("evaluator"), TEACHER);
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id)"
        + " values (?, ?, ?)", course, run, TEACHER);
    return new Calibrated(family, rubric);
  }

  private UUID goldenSetVersion(UUID course) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')", family, course, "GF-" + family, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
        + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())", version, family, TEACHER);
    return version;
  }

  /** @param family familia de la rúbrica del docente
   * @param rubric versión calibrada de esa rúbrica */
  private record Calibrated(UUID family, UUID rubric) { }
}

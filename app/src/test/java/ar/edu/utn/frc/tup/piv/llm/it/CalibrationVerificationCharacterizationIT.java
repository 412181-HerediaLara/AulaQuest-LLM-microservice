package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

/**
 * Cerrojo de caracterización del baseline de creación, claim, activación y cola global compartida
 * de calibración antes del refactor de Fase 7 (paquete 2). Aísla todo por UUID de curso y borra
 * explícitamente sus propias filas al final; nunca usa {@code sleep} ni reintentos y no depende del
 * scheduler global (la suite ya lo espacia vía {@code AbstractIntegrationIT}). No implementa D-102,
 * V50 ni contratos nuevos.
 */
class CalibrationVerificationCharacterizationIT extends AbstractIntegrationIT {
  static final UUID PLATFORM_RUBRIC = UUID.fromString("10000000-0000-0000-0000-000000000002");

  @Autowired CalibrationRunRepository runs;
  @Autowired CalibrationActivationService activation;
  @Autowired CalibrationMigrationConfirmation confirmations;

  private UUID course;
  private UUID rubricVersion;
  private UUID goldenVersion;
  private UUID platformGoldenVersion;
  private UUID adapter;
  private UUID deployment;

  /** El claim de calibración es global: drena corridas residuales de otros ITs para reclamar sólo las propias. */
  @BeforeEach
  void drainSharedCalibrationQueue() {
    while (true) {
      var claimed = runs.claimNextQueued();
      if (claimed.isEmpty()) {
        return;
      }
      runs.fail(claimed.orElseThrow().id(), "TEST_DRAINED", "Fila residual de otro IT");
    }
  }

  /**
   * Borra sólo las filas mutables creadas por este test. Las versiones publicadas de rúbrica y
   * golden set son append-only por trigger ({@code V2__golden_set_calibration_domain.sql:193-205}:
   * {@code prevent_published_version_mutation}), así que no se pueden borrar: quedan aisladas por
   * UUID aleatorio de familia/versión, igual que en {@code CalibrationPersistenceIT}. La tabla
   * {@code audit_events} también es append-only; sus filas de esta corrida no se pueden eliminar.
   */
  @AfterEach
  void removeOnlyRowsCreatedByThisTest() {
    if (course != null) {
      // Activar fija el equipo certificado en el curso (course_function_model_config) y esa fila
      // referencia al despliegue: la crea el escenario, así que la limpia el escenario.
      jdbc.update("delete from llm.course_function_model_backups where course_cohort_id = ?", course);
      jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
      jdbc.update("delete from llm.calibration_course_baselines where course_id = ?", course);
      jdbc.update("delete from llm.active_calibrations where course_id=?", course);
      jdbc.update("delete from llm.challenge_calibration_assignments where course_id=?", course);
      jdbc.update("delete from llm.calibration_runs where course_id=?", course);
    }
    if (deployment != null) {
      jdbc.update("delete from llm.calibration_runs where model_deployment_id=?", deployment);
      jdbc.update("delete from llm.model_deployments where id=?", deployment);
    }
    if (adapter != null) {
      jdbc.update("delete from llm.model_adapters where id=?", adapter);
    }
  }

  private CallerIdentity actor() {
    return new CallerIdentity(
        "admin-service", TEACHER, "req-" + UUID.randomUUID(), "trace-" + UUID.randomUUID());
  }

  /** Siembra rúbrica, golden set y deployment publicados y propios del curso para poder crear corridas. */
  private void seedCourseCalibrationInputs(UUID courseId) {
    course = courseId;
    UUID rubricFamily = UUID.randomUUID();
    rubricVersion = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rubric_families (id, scope, course_id, name, next_version,"
            + " created_by_user_id, organization_id) values (?, 'COURSE', ?, ?, 2, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamily,
        courseId,
        "R " + rubricFamily,
        TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id,"
            + " published_at, name) values (?,?,1,'PUBLISHED',?, now(), 'R')",
        rubricVersion,
        rubricFamily,
        TEACHER);
    jdbc.update(
        "insert into llm.rubric_dimension_v2 (rubric_version_id, dimension_key, label, criterion,"
            + " anchors, weight) select ?, dimension_key, label, criterion, anchors, weight from"
            + " llm.rubric_dimension_v2 where rubric_version_id = ?",
        rubricVersion,
        PLATFORM_RUBRIC);
    UUID goldenFamily = UUID.randomUUID();
    goldenVersion = UUID.randomUUID();
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, course_id, name, next_version,"
            + " created_by_user_id, organization_id) values (?, 'COURSE', ?, ?, 2, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamily,
        courseId,
        "G " + goldenFamily,
        TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
            + " published_at) values (?,?,1,'PUBLISHED',?, now())",
        goldenVersion,
        goldenFamily,
        TEACHER);
    adapter = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapter,
        "adp-" + adapter,
        TEACHER);
    deployment = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_deployments (id, adapter_id, model_id, model_version, credential_id,"
            + " provider_key) values (?,?,?,?,?,'openai-compatible')",
        deployment,
        adapter,
        "m-" + deployment,
        "v1",
        null);
  }

  /** Crea, reclama y cierra como PASSED una corrida de curso, por el mismo camino que el worker. */
  private CalibrationRunRepository.Run createAndPassCourseRun() {
    var run =
        runs.createCourse(
            course,
            new CalibrationRunRepository.CalibrationTarget(rubricVersion, goldenVersion, deployment),
            UUID.randomUUID(),
            TEACHER);
    assertThat(run.state()).isEqualTo("QUEUED");
    assertThat(run.stage()).isEqualTo("COURSE");
    assertThat(runs.claimNextQueued().orElseThrow().id()).isEqualTo(run.id());
    runs.finish(run.id(), true, BigDecimal.ONE, 1);
    assertThat(runs.byId(run.id()).orElseThrow().state()).isEqualTo("PASSED");
    return run;
  }

  private void seedPlatformGolden() {
    UUID platformGoldenFamily = UUID.randomUUID();
    platformGoldenVersion = UUID.randomUUID();
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, 2, ?, 'a0000000-0000-4000-8000-000000000001')",
        platformGoldenFamily,
        "P " + platformGoldenFamily,
        TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
            + " published_at) values (?,?,1,'PUBLISHED',?, now())",
        platformGoldenVersion,
        platformGoldenFamily,
        TEACHER);
  }

  @Test
  void createsClaimsAndActivatesACourseCalibration() {
    UUID courseId = UUID.randomUUID();
    seedCourseCalibrationInputs(courseId);
    var run = createAndPassCourseRun();
    String token = confirmations.issue(courseId, run.id(), Set.of());

    activation.activateAndMigrate(courseId, run.id(), actor(), token, Set.of());

    Integer active =
        jdbc.queryForObject(
            "select count(*) from llm.active_calibrations where course_id=? and calibration_run_id=?",
            Integer.class,
            courseId,
            run.id());
    assertThat(active).isEqualTo(1);
  }

  @Test
  void claimIsGlobalAndServesRunsFromUnrelatedOwners() {
    UUID courseId = UUID.randomUUID();
    seedCourseCalibrationInputs(courseId);
    var courseRun = createAndPassCourseRun();
    assertThat(runs.byId(courseRun.id()).orElseThrow().state()).isEqualTo("PASSED");

    seedPlatformGolden();
    var platformRun =
        runs.createPlatform(
            new CalibrationRunRepository.CalibrationTarget(
                PLATFORM_RUBRIC, platformGoldenVersion, deployment),
            TEACHER);

    var claimed = runs.claimNextQueued().orElseThrow();
    assertThat(claimed.id())
        .as("el mismo claim global sirve una corrida sin dueño de curso")
        .isEqualTo(platformRun.id());
    assertThat(claimed.stage()).isEqualTo("PLATFORM");
    assertThat(claimed.courseId()).isNull();
  }

  @Test
  void activationRollsBackWhenTheAuditInsertFails() {
    UUID courseId = UUID.randomUUID();
    seedCourseCalibrationInputs(courseId);
    var run = createAndPassCourseRun();
    String token = confirmations.issue(courseId, run.id(), Set.of());
    CallerIdentity invalidActor = new CallerIdentity(null, TEACHER, "req-null-service", "trace");

    assertThatThrownBy(
            () -> activation.activateAndMigrate(courseId, run.id(), invalidActor, token, Set.of()))
        .as("el insert de auditoría falla por actor_service NOT NULL")
        .isInstanceOf(DataAccessException.class);

    Integer active =
        jdbc.queryForObject(
            "select count(*) from llm.active_calibrations where course_id=?", Integer.class, courseId);
    assertThat(active)
        .as("la fila escrita antes del fallo se revierte con la transacción")
        .isZero();
    assertThat(runs.byId(run.id()).orElseThrow().state()).isEqualTo("PASSED");

    assertThatThrownBy(
            () -> activation.activateAndMigrate(courseId, run.id(), actor(), token, Set.of()))
        .as("el token en memoria se consumió antes del rollback y no se restaura")
        .isInstanceOf(IllegalStateException.class);
  }
}

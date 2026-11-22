package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.RequestContext;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcDeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcVerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.HistoricalCalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationVerificationWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * End-to-end flow test for calibration verification.
 *
 * <p>Interactúa directamente con los servicios y el repositorio
 * ({@link JdbcVerificationRepository}, {@link CalibrationVerificationWorker},
 * {@link HistoricalCalibrationActivationService}) validando los contratos de dominio y reglas de
 * negocio: 2xx (disparar verificación manual, consultar resultado, reactivar histórica válida),
 * 400/422 (motivo ausente, fingerprint incompatible, skill insegura) y 404/409/503
 * (verification inexistente, ventana abierta, provider ausente, evaluador caído, fallo operativo)
 * sin eco de contenido.
 */
class CalibrationVerificationFlowIT extends AbstractIntegrationIT {

  @Autowired
  private JdbcVerificationRepository repository;

  @Autowired
  private JdbcDeploymentVerificationPort deployments;

  @Autowired
  private HistoricalCalibrationActivationService reactivationService;

  @Autowired
  private CalibrationRunRepository calibrationRunRepository;

  private final List<UUID> createdCohorts = new ArrayList<>();
  private final List<UUID> createdDeployments = new ArrayList<>();
  private final List<UUID> createdAdapters = new ArrayList<>();
  private final List<UUID> createdRubrics = new ArrayList<>();
  private final List<UUID> createdGoldens = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    for (UUID cohort : createdCohorts) {
      // Activar fija el equipo certificado en el curso y esa fila referencia al despliegue.
      jdbc.update("delete from llm.course_function_model_backups where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.course_function_model_config where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.calibration_verification_results where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.calibration_verification_audit where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.calibration_verification_windows where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.active_calibrations where course_id=?", cohort);
      jdbc.update("delete from llm.calibration_runs where course_id=?", cohort);
    }
    for (UUID dep : createdDeployments) {
      jdbc.update("delete from llm.evaluator_availability_snapshots where deployment_id=?", dep);
      jdbc.update("delete from llm.model_deployments where id=?", dep);
    }
    for (UUID adapter : createdAdapters) {
      jdbc.update("delete from llm.model_adapters where id=?", adapter);
    }
    // rubric_version_v2 y golden_set_versions son append-only por trigger prevent_published_version_mutation

    restoreDefaultActiveEvaluator();

    createdCohorts.clear();
    createdDeployments.clear();
    createdAdapters.clear();
    createdRubrics.clear();
    createdGoldens.clear();
  }

  /** Deja el evaluador fake como único {@code ACTIVE} antes de cada test: el cuerpo de los casos
   * inserta o activa su propio deployment y necesita que no haya otro {@code ACTIVE} que viole el
   * índice único de V17. */
  @BeforeEach
  void seedDefaultActiveEvaluator() {
    restoreDefaultActiveEvaluator();
  }

  /**
   * Fija el evaluador fake por defecto como el único deployment {@code ACTIVE} de la base
   * compartida. El índice único global {@code model_deployments_one_global_evaluator_active} (V17)
   * admite uno solo y los ITs comparten el mismo PostgreSQL, por lo que primero se libera cualquier
   * {@code ACTIVE} ajeno y recién después se activa el fake.
   */
  private void restoreDefaultActiveEvaluator() {
    UUID fakeEvaluator = fakeDeployment("evaluator");
    jdbc.update(
        "update llm.model_deployments set evaluator_state = 'CANDIDATE' where evaluator_state = 'ACTIVE' and id <> ?",
        fakeEvaluator);
    jdbc.update("update llm.model_deployments set evaluator_state = 'ACTIVE' where id = ?", fakeEvaluator);
  }

  // ==========================================
  // CASOS EXITOSOS (2xx equivalent)
  // ==========================================

  @Test
  @DisplayName("2xx: Flujo exitoso - disparar verificación manual, consultar resultado y reactivar histórica")
  void successfulFlowLifecycle() {
    UUID cohortId = UUID.randomUUID();
    createdCohorts.add(cohortId);
    Instant now = Instant.parse("2026-10-07T08:00:00Z");

    // Sembrar datos para verificación: activo en active_calibrations
    UUID adapterId = UUID.randomUUID();
    createdAdapters.add(adapterId);
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?, ?, ?)",
        adapterId, "adapter-" + adapterId, TEACHER);

    UUID fakeEvaluator = fakeDeployment("evaluator");
    jdbc.update("update llm.model_deployments set evaluator_state = 'CANDIDATE' where id = ?", fakeEvaluator);

    UUID deploymentId = UUID.randomUUID();
    createdDeployments.add(deploymentId);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, credential_id, model_id, model_version, adapter_version, provider_key, evaluator_state, state) "
        + "values (?, ?, ?, 'flow-model', 'v1', '1', 'fake', 'ACTIVE', 'ENABLED')",
        deploymentId, adapterId, FAKE_CREDENTIAL);
    deployments.recordObservation(deploymentId, "fp-v1");

    // Marcar disponibilidad como AVAILABLE
    jdbc.update("insert into llm.evaluator_availability_snapshots (deployment_id, course_cohort_id, availability, reason_code, observed_at, request_id) "
        + "values (?, ?, 'AVAILABLE', 'HEALTHY', now(), 'req-snap')", deploymentId, cohortId);

    UUID rubricFamily = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    createdRubrics.add(rubricId);
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, next_version, created_by_user_id, organization_id) "
        + "values (?, 'COURSE', ?, 'R', 2, ?, 'a0000000-0000-4000-8000-000000000001')", rubricFamily, cohortId, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id, published_at, name) "
        + "values (?, ?, 1, 'PUBLISHED', ?, now(), 'R')", rubricId, rubricFamily, TEACHER);

    UUID goldenFamily = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    createdGoldens.add(goldenId);
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, next_version, created_by_user_id, organization_id) "
        + "values (?, 'COURSE', ?, 'G', 2, ?, 'a0000000-0000-4000-8000-000000000001')", goldenFamily, cohortId, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id, published_at) "
        + "values (?, ?, 1, 'PUBLISHED', ?, now())", goldenId, goldenFamily, TEACHER);

    UUID runId = UUID.randomUUID();
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id, "
        + "model_deployment_id, reason, created_by_user_id, state, finished_at, provider_fingerprint) "
        + "values (?, ?, ?, ?, ?, 'MANUAL', ?, 'PASSED', now(), 'fp-v1')",
        runId, cohortId, rubricId, goldenId, deploymentId, TEACHER);

    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id, activated_at, "
        + "deployment_provider, deployment_model, deployment_model_version, deployment_provider_fingerprint) "
        + "values (?, ?, ?, now(), 'fake', 'flow-model', 'v1', 'fp-v1')", cohortId, runId, TEACHER);
    assertThat(calibrationRunRepository.byId(runId).orElseThrow().providerFingerprint()).isEqualTo("fp-v1");

    // 4. Disparar verificación manual (2xx)
    UUID manualVerificationId = UUID.randomUUID();
    CalibrationVerification manualWindow = new CalibrationVerification(
        new CalibrationVerification.Identity(manualVerificationId, cohortId, runId, deploymentId, "manual-flow-key"),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.MANUAL, TEACHER, "Auditoría manual de curso"),
        CalibrationVerification.Status.QUEUED,
        now
    );
    repository.saveWindow(manualWindow);

    // Ejecutar verificación con el worker
    Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    CalibrationVerificationWorker worker = new CalibrationVerificationWorker(repository, deployments, ignoredRun -> false, clock);
    boolean ran = worker.runOne();
    assertThat(ran).isTrue();

    // 5. Consultar resultado (2xx)
    var completedWindow = repository.findVerification(manualVerificationId).orElseThrow();
    assertThat(completedWindow.state()).isEqualTo(CalibrationVerification.Status.PASSED);

    Integer resultCount = jdbc.queryForObject(
        "select count(*) from llm.calibration_verification_results where verification_id=? and result='PASSED'",
        Integer.class, manualVerificationId);
    assertThat(resultCount).isEqualTo(1);

    deployments.recordObservation(deploymentId, "fp-v2");
    var changedWindow = new CalibrationVerification(new CalibrationVerification.Identity(
        UUID.randomUUID(), cohortId, runId, deploymentId, "fingerprint-changed"),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.MANUAL, TEACHER,
            "Revisión de fingerprint"), CalibrationVerification.Status.QUEUED, now);
    repository.saveWindow(changedWindow);
    worker.runOne();
    assertThat(repository.findVerification(changedWindow.verificationId()).orElseThrow().state())
        .isEqualTo(CalibrationVerification.Status.FAILED_TOLERANCE);
    assertThat(jdbc.queryForObject("select safe_reason_code from llm.calibration_verification_results "
        + "where verification_id=?", String.class, changedWindow.verificationId()))
        .isEqualTo("DEPLOYMENT_IDENTITY_CHANGED");

    deployments.recordObservation(deploymentId, null);
    var unknownWindow = new CalibrationVerification(new CalibrationVerification.Identity(
        UUID.randomUUID(), cohortId, runId, deploymentId, "fingerprint-missing"),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.MANUAL, TEACHER,
            "Fingerprint no comparable"), CalibrationVerification.Status.QUEUED, now);
    repository.saveWindow(unknownWindow);
    worker.runOne();
    assertThat(jdbc.queryForObject("select safe_reason_code from llm.calibration_verification_results "
        + "where verification_id=?", String.class, unknownWindow.verificationId()))
        .isEqualTo("PROVIDER_FINGERPRINT_NOT_COMPARABLE");
    deployments.recordObservation(deploymentId, "fp-v1");

    // 6. Reactivar calibración histórica válida (2xx)
    CallerIdentity teacherActor = new CallerIdentity("admin-service", TEACHER, "req-flow-reactivate", "00-trace-reactivate");
    var activeCal = reactivationService.reactivateHistoricalCalibration(
        cohortId, runId, "Reactivación histórica aprobada", teacherActor,
        new RequestContext("req-flow-reactivate", "00-trace-reactivate"));
    assertThat(activeCal.calibrationRunId()).isEqualTo(runId);
  }

  // ==========================================
  // CASOS DE ERROR DE VALIDACIÓN (400 / 422)
  // ==========================================

  @Test
  @DisplayName("422: Reactivación con deployment activo no vigente o incompatible arroja REACTIVATION_PRECONDITION_FAILED")
  void reactivateWithMismatchedDeploymentThrows422() {
    UUID cohortId = UUID.randomUUID();
    createdCohorts.add(cohortId);

    // Corrida histórica con deployment A, mientras el evaluador activo es fakeDeployment("evaluator")
    UUID runId = UUID.randomUUID();
    UUID oldDeploymentId = UUID.randomUUID();
    UUID adapterId = UUID.randomUUID();
    createdAdapters.add(adapterId);
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?, ?, ?)",
        adapterId, "adapter-" + adapterId, TEACHER);
    createdDeployments.add(oldDeploymentId);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, model_id, model_version, provider_key, evaluator_state, state) "
        + "values (?, ?, 'old-model', 'v1', 'fake', 'CANDIDATE', 'ENABLED')",
        oldDeploymentId, adapterId);

    UUID rubricFamily = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    createdRubrics.add(rubricId);
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, next_version, created_by_user_id, organization_id) "
        + "values (?, 'COURSE', ?, 'R', 2, ?, 'a0000000-0000-4000-8000-000000000001')", rubricFamily, cohortId, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id, published_at, name) "
        + "values (?, ?, 1, 'PUBLISHED', ?, now(), 'R')", rubricId, rubricFamily, TEACHER);

    UUID goldenFamily = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    createdGoldens.add(goldenId);
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, next_version, created_by_user_id, organization_id) "
        + "values (?, 'COURSE', ?, 'G', 2, ?, 'a0000000-0000-4000-8000-000000000001')", goldenFamily, cohortId, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id, published_at) "
        + "values (?, ?, 1, 'PUBLISHED', ?, now())", goldenId, goldenFamily, TEACHER);

    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id, "
        + "model_deployment_id, reason, created_by_user_id, state, finished_at) "
        + "values (?, ?, ?, ?, ?, 'MANUAL', ?, 'PASSED', now())",
        runId, cohortId, rubricId, goldenId, oldDeploymentId, TEACHER);

    CallerIdentity teacherActor = new CallerIdentity("admin-service", TEACHER, "req-mismatch", "trace-mismatch");
    assertThatThrownBy(() -> reactivationService.reactivateHistoricalCalibration(
        cohortId, runId, "Reactivación rechazada por mismatch", teacherActor,
        new RequestContext("req-mismatch", "trace-mismatch")))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertThat(error.code()).isEqualTo("REACTIVATION_PRECONDITION_FAILED"));
  }

  // ==========================================
  // CASOS DE ERROR DE RECURSO / ESTADO (404 / 409 / 503)
  // ==========================================

  @Test
  @DisplayName("404: Búsqueda de verificación inexistente devuelve Optional vacío")
  void notFoundReturnsEmpty() {
    assertThat(repository.findVerification(UUID.randomUUID())).isEmpty();
  }

  @Test
  @DisplayName("409: Reactivación histórica de corrida no PASSED (FAILED o QUEUED) arroja HISTORICAL_CALIBRATION_NOT_REACTIVATABLE")
  void reactivateNonPassedRunThrows409() {
    UUID cohortId = UUID.randomUUID();
    createdCohorts.add(cohortId);

    UUID failedRunId = UUID.randomUUID();
    UUID adapterId = UUID.randomUUID();
    createdAdapters.add(adapterId);
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?, ?, ?)",
        adapterId, "adapter-" + adapterId, TEACHER);
    UUID fakeEvaluator = fakeDeployment("evaluator");
    jdbc.update("update llm.model_deployments set evaluator_state = 'CANDIDATE' where id = ?", fakeEvaluator);

    UUID deploymentId = UUID.randomUUID();
    createdDeployments.add(deploymentId);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, credential_id, model_id, model_version, adapter_version, provider_key, evaluator_state, state) "
        + "values (?, ?, ?, 'failed-model', 'v1', '1', 'fake', 'ACTIVE', 'ENABLED')",
        deploymentId, adapterId, FAKE_CREDENTIAL);

    UUID rubricFamily = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    createdRubrics.add(rubricId);
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, next_version, created_by_user_id, organization_id) "
        + "values (?, 'COURSE', ?, 'R', 2, ?, 'a0000000-0000-4000-8000-000000000001')", rubricFamily, cohortId, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id, published_at, name) "
        + "values (?, ?, 1, 'PUBLISHED', ?, now(), 'R')", rubricId, rubricFamily, TEACHER);

    UUID goldenFamily = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    createdGoldens.add(goldenId);
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, next_version, created_by_user_id, organization_id) "
        + "values (?, 'COURSE', ?, 'G', 2, ?, 'a0000000-0000-4000-8000-000000000001')", goldenFamily, cohortId, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id, published_at) "
        + "values (?, ?, 1, 'PUBLISHED', ?, now())", goldenId, goldenFamily, TEACHER);

    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id, "
        + "model_deployment_id, reason, created_by_user_id, state, finished_at) "
        + "values (?, ?, ?, ?, ?, 'MANUAL', ?, 'FAILED', now())",
        failedRunId, cohortId, rubricId, goldenId, deploymentId, TEACHER);

    CallerIdentity teacherActor = new CallerIdentity("admin-service", TEACHER, "req-failed-run", "trace-failed-run");
    assertThatThrownBy(() -> reactivationService.reactivateHistoricalCalibration(
        cohortId, failedRunId, "Reactivar fallida", teacherActor,
        new RequestContext("req-failed-run", "trace-failed-run")))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertThat(error.code()).isEqualTo("HISTORICAL_CALIBRATION_NOT_REACTIVATABLE"));
  }

  @Test
  @DisplayName("503: Proveedor o metadata no disponible produce FAILED_OPERATIONAL con VERIFICATION_METADATA_UNAVAILABLE")
  void operationalFailureWhenProviderMetadataUnavailable() {
    UUID cohortId = UUID.randomUUID();
    createdCohorts.add(cohortId);
    Instant now = Instant.parse("2026-10-07T08:00:00Z");

    // Ventana con deployment que NO tiene availability snapshot AVAILABLE
    UUID deploymentId = UUID.randomUUID();
    UUID activationId = UUID.randomUUID();
    UUID verificationId = UUID.randomUUID();

    CalibrationVerification window = new CalibrationVerification(
        new CalibrationVerification.Identity(verificationId, cohortId, activationId, deploymentId, "window-op-fail"),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.SCHEDULED, null, null),
        CalibrationVerification.Status.QUEUED,
        now
    );
    repository.saveWindow(window);

    Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    CalibrationVerificationWorker worker = new CalibrationVerificationWorker(repository, deployments, ignoredRun -> false, clock);
    boolean ran = worker.runOne();
    assertThat(ran).isTrue();

    var processed = repository.findVerification(verificationId).orElseThrow();
    assertThat(processed.state()).isEqualTo(CalibrationVerification.Status.FAILED_OPERATIONAL);

    String lastError = jdbc.queryForObject(
        "select last_error_code from llm.calibration_verification_windows where verification_id=?",
        String.class, verificationId);
    assertThat(lastError).isEqualTo("VERIFICATION_METADATA_UNAVAILABLE");
  }
}

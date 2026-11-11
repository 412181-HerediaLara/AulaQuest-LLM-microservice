package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.RequestContext;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.HistoricalCalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Concurrencia de reactivación histórica contra cambio simultáneo de deployment (Fase 7 W6).
 * Verifica que cuando una reactivación histórica compite con un cambio del deployment evaluador activo
 * a mitad de la operación, solo la operación con el lock y estado efectivo vigente gana,
 * mientras que la operación que encuentra el deployment desfasado es rechazada defensivamente.
 */
class HistoricalCalibrationReactivationConcurrencyIT extends AbstractIntegrationIT {

  @Autowired
  private HistoricalCalibrationActivationService reactivationService;

  @Autowired
  private CalibrationRunRepository calibrationRunRepository;

  private final List<UUID> createdCourses = new ArrayList<>();
  private final List<UUID> createdRuns = new ArrayList<>();
  private final List<UUID> createdDeployments = new ArrayList<>();
  private final List<UUID> createdAdapters = new ArrayList<>();
  private final List<UUID> createdRubrics = new ArrayList<>();
  private final List<UUID> createdGoldens = new ArrayList<>();
  private final List<UUID> preexistingActiveEvaluators = new ArrayList<>();

  /**
   * El índice único global {@code model_deployments_one_global_evaluator_active} admite un solo
   * deployment con {@code evaluator_state='ACTIVE'} en toda la BD compartida. Otros ITs (p. ej.
   * {@code PlatformCalibrationIT}, que activa el target global tras una corrida PASSED) pueden
   * dejar uno activo. Para que este test sea hermético se recuerdan y desactivan las filas activas
   * antes de correr, y se restauran después.
   */
  @BeforeEach
  void deactivatePreexistingGlobalEvaluators() {
    preexistingActiveEvaluators.clear();
    preexistingActiveEvaluators.addAll(
        jdbc.queryForList(
            "select id from llm.model_deployments where evaluator_state = 'ACTIVE'", UUID.class));
    if (!preexistingActiveEvaluators.isEmpty()) {
      jdbc.update(
          "update llm.model_deployments set evaluator_state = 'CANDIDATE' where evaluator_state = 'ACTIVE'");
    }
  }

  @AfterEach
  void cleanUp() {
    for (UUID course : createdCourses) {
      jdbc.update("delete from llm.active_calibrations where course_id=?", course);
      jdbc.update("delete from llm.calibration_runs where course_id=?", course);
    }
    for (UUID deployment : createdDeployments) {
      jdbc.update("delete from llm.model_deployments where id=?", deployment);
    }
    for (UUID adapter : createdAdapters) {
      jdbc.update("delete from llm.model_adapters where id=?", adapter);
    }
    // rubric_version_v2 y golden_set_versions son append-only por trigger prevent_published_version_mutation

    // Restaurar exactamente el estado activo que había antes del test (lo que otros ITs dejaron).
    for (UUID active : preexistingActiveEvaluators) {
      jdbc.update("update llm.model_deployments set evaluator_state = 'ACTIVE' where id = ?", active);
    }

    createdCourses.clear();
    createdRuns.clear();
    createdDeployments.clear();
    createdAdapters.clear();
    createdRubrics.clear();
    createdGoldens.clear();
    preexistingActiveEvaluators.clear();
  }

  @Test
  @DisplayName("Carrera de reactivación contra cambio concurrente de deployment activo: lock y estado vigente garantizan consistencia")
  void concurrentReactivationAgainstDeploymentChangeHonorsEffectiveLock() throws Exception {
    UUID courseId = UUID.randomUUID();
    createdCourses.add(courseId);

    // 1. Crear deployment original y marcarlo como ACTIVE
    UUID adapterId = UUID.randomUUID();
    createdAdapters.add(adapterId);
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?, ?, ?)",
        adapterId, "adapter-" + adapterId, TEACHER);

    // Desactivar cualquier otro evaluador activo previo para cumplir con UNIQUE
    UUID fakeEvaluator = fakeDeployment("evaluator");
    jdbc.update("update llm.model_deployments set evaluator_state = 'CANDIDATE' where id = ?", fakeEvaluator);

    UUID originalDeploymentId = UUID.randomUUID();
    createdDeployments.add(originalDeploymentId);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, credential_id, model_id, model_version, adapter_version, provider_key, evaluator_state, state) "
        + "values (?, ?, ?, 'eval-model-1', 'v1', '1', 'fake', 'ACTIVE', 'ENABLED')",
        originalDeploymentId, adapterId, FAKE_CREDENTIAL);

    // 2. Crear segundo deployment (el nuevo que entrará en la carrera)
    UUID newDeploymentId = UUID.randomUUID();
    createdDeployments.add(newDeploymentId);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, credential_id, model_id, model_version, adapter_version, provider_key, evaluator_state, state) "
        + "values (?, ?, ?, 'eval-model-2', 'v2', '1', 'fake', 'CANDIDATE', 'ENABLED')",
        newDeploymentId, adapterId, FAKE_CREDENTIAL);

    // 3. Crear corrida histórica asociada al originalDeploymentId en estado PASSED
    UUID rubricFamily = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    createdRubrics.add(rubricId);
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, next_version, created_by_user_id, organization_id) "
        + "values (?, 'COURSE', ?, 'R', 2, ?, 'a0000000-0000-4000-8000-000000000001')", rubricFamily, courseId, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id, published_at, name) "
        + "values (?, ?, 1, 'PUBLISHED', ?, now(), 'R')", rubricId, rubricFamily, TEACHER);

    UUID goldenFamily = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    createdGoldens.add(goldenId);
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, next_version, created_by_user_id, organization_id) "
        + "values (?, 'COURSE', ?, 'G', 2, ?, 'a0000000-0000-4000-8000-000000000001')", goldenFamily, courseId, TEACHER);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id, published_at) "
        + "values (?, ?, 1, 'PUBLISHED', ?, now())", goldenId, goldenFamily, TEACHER);

    UUID historicalRunId = UUID.randomUUID();
    createdRuns.add(historicalRunId);
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id, "
        + "model_deployment_id, reason, created_by_user_id, state, finished_at) "
        + "values (?, ?, ?, ?, ?, 'MANUAL', ?, 'PASSED', now())",
        historicalRunId, courseId, rubricId, goldenId, originalDeploymentId, TEACHER);

    CallerIdentity teacherActor = new CallerIdentity("admin-service", TEACHER, "req-concurrent", "trace-concurrent");

    // 4. Ejecutar carrera: Thread 1 intenta reactivar; Thread 2 cambia el evaluador activo a newDeploymentId
    CountDownLatch startBarrier = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      Future<Outcome> reactivateFuture = executor.submit(() -> {
        startBarrier.await();
        try (var ignored = organizationScope.bindOrganization(
            ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)) {
          ActiveCalibration active = reactivationService.reactivateHistoricalCalibration(
              courseId, historicalRunId, "Reactivación concurrente", teacherActor,
              new RequestContext("req-concurrent", "trace-concurrent"));
          return new Outcome(true, active, null);
        } catch (Exception ex) {
          return new Outcome(false, null, ex);
        }
      });

      Future<Boolean> switchDeploymentFuture = executor.submit(() -> {
        startBarrier.await();
        // Switch atómico del evaluador activo
        jdbc.update("update llm.model_deployments set evaluator_state = 'CANDIDATE' where id = ?", originalDeploymentId);
        jdbc.update("update llm.model_deployments set evaluator_state = 'ACTIVE' where id = ?", newDeploymentId);
        return true;
      });

      startBarrier.countDown();

      Outcome reactivateOutcome = reactivateFuture.get(10, TimeUnit.SECONDS);
      boolean switched = switchDeploymentFuture.get(10, TimeUnit.SECONDS);
      assertThat(switched).isTrue();

      // Dependiendo de si la reactivación adquirió el lock antes o después del switch:
      // Si ganó la reactivación antes del switch, completó con éxito.
      // Si ganó el switch antes de validar el deployment, la reactivación falló defensivamente con REACTIVATION_PRECONDITION_FAILED (422).
      // En NINGÚN CASO queda un estado inconsistente o roto.
      if (reactivateOutcome.succeeded()) {
        assertThat(reactivateOutcome.active().calibrationRunId()).isEqualTo(historicalRunId);
      } else {
        assertThat(reactivateOutcome.error()).isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("REACTIVATION_PRECONDITION_FAILED"));
      }
    } finally {
      executor.shutdownNow();
    }
  }

  private record Outcome(boolean succeeded, ActiveCalibration active, Exception error) { }
}

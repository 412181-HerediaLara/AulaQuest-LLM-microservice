package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationVerificationWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Concurrencia de ventanas de verificación periódica (Fase 7 W6).
 * Verifica que dos disparos (uno manual y uno programado) sobre la misma
 * activation_id y window_key producen una sola ventana por el UNIQUE en
 * llm.calibration_verification_windows, y dos workers compitiendo ejecutan exactamente una corrida.
 */
class PeriodicVerificationWindowConcurrencyIT extends AbstractIntegrationIT {

  @Autowired
  private VerificationRepository repository;

  @Autowired
  private DeploymentVerificationPort deployments;

  private final List<UUID> createdCohorts = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    for (UUID cohort : createdCohorts) {
      jdbc.update("delete from llm.calibration_verification_results where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.calibration_verification_windows where course_cohort_id=?", cohort);
      jdbc.update("delete from llm.verification_policies where course_cohort_id=?", cohort);
    }
    createdCohorts.clear();
  }

  @Test
  @DisplayName("Dos disparos simultáneos (manual y programado) con misma activation y window_key guardan exactamente 1 ventana")
  void concurrentDispatchesForSameActivationAndWindowKeyCreateSingleWindow() throws Exception {
    UUID cohortId = UUID.randomUUID();
    UUID activationId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    createdCohorts.add(cohortId);

    String windowKey = "window-20261007T080000Z";
    Instant now = Instant.parse("2026-10-07T08:00:00Z");

    CalibrationVerification scheduledWindow = new CalibrationVerification(
        new CalibrationVerification.Identity(UUID.randomUUID(), cohortId, activationId, deploymentId, windowKey),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.SCHEDULED, null, null),
        CalibrationVerification.Status.QUEUED,
        now
    );

    CalibrationVerification manualWindow = new CalibrationVerification(
        new CalibrationVerification.Identity(UUID.randomUUID(), cohortId, activationId, deploymentId, windowKey),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.MANUAL, TEACHER, "Verificación manual"),
        CalibrationVerification.Status.QUEUED,
        now
    );

    CountDownLatch startBarrier = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      Future<CalibrationVerification> scheduledFuture = executor.submit(() -> {
        startBarrier.await();
        return repository.saveWindow(scheduledWindow);
      });

      Future<CalibrationVerification> manualFuture = executor.submit(() -> {
        startBarrier.await();
        return repository.saveWindow(manualWindow);
      });

      startBarrier.countDown();

      CalibrationVerification firstResult = scheduledFuture.get(10, TimeUnit.SECONDS);
      CalibrationVerification secondResult = manualFuture.get(10, TimeUnit.SECONDS);

      assertThat(firstResult).isNotNull();
      assertThat(secondResult).isNotNull();

      // Ambos retornan la misma ventana existente en la BD
      assertThat(firstResult.verificationId()).isEqualTo(secondResult.verificationId());

      Integer countInDb = jdbc.queryForObject(
          "select count(*) from llm.calibration_verification_windows where activation_id=? and window_key=?",
          Integer.class,
          activationId,
          windowKey
      );
      assertThat(countInDb).as("exactamente una ventana debe existir en la base de datos por el UNIQUE").isEqualTo(1);

      // Ahora demostramos que 2 instancias de worker compitiendo por esa ventana ejecutan exactamente una corrida
      Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);
      CalibrationVerificationWorker worker1 = new CalibrationVerificationWorker(
          repository, deployments, fixedClock);
      CalibrationVerificationWorker worker2 = new CalibrationVerificationWorker(
          repository, deployments, fixedClock);

      CountDownLatch workerBarrier = new CountDownLatch(1);
      Future<Boolean> run1 = executor.submit(() -> {
        workerBarrier.await();
        return worker1.runOne();
      });
      Future<Boolean> run2 = executor.submit(() -> {
        workerBarrier.await();
        return worker2.runOne();
      });

      workerBarrier.countDown();

      boolean executed1 = run1.get(10, TimeUnit.SECONDS);
      boolean executed2 = run2.get(10, TimeUnit.SECONDS);

      int runsExecuted = (executed1 ? 1 : 0) + (executed2 ? 1 : 0);
      assertThat(runsExecuted).as("exactamente un worker debe reclamar y procesar la ventana").isEqualTo(1);

      Integer resultsCount = jdbc.queryForObject(
          "select count(*) from llm.calibration_verification_results where verification_id=?",
          Integer.class,
          firstResult.verificationId()
      );
      assertThat(resultsCount).as("se debe generar exactamente un resultado de verificación sin corrida duplicada").isEqualTo(1);

    } finally {
      executor.shutdownNow();
    }
  }
}

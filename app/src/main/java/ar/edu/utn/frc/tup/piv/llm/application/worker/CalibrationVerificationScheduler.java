package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Crea cada día una ventana de verificación por cada calibración vigente, de
 * curso y de desafío. Las ventanas las procesa {@link
 * CalibrationVerificationWorker}. La clave de la ventana lleva el día (UTC),
 * así que correr el trabajo dos veces el mismo día no crea una segunda
 * ventana.
 */
@Component
@ConditionalOnProperty(name = "llm.calibrations.verification.enabled", havingValue = "true",
    matchIfMissing = true)
public class CalibrationVerificationScheduler {
  /** Prefijo de la clave de las ventanas programadas. */
  static final String WINDOW_KEY_PREFIX = "DAILY_";
  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationVerificationScheduler.class);
  /** Calibraciones vigentes y persistencia de ventanas. */
  private final VerificationRepository repository;
  /** Reloj inyectado. */
  private final Clock clock;

  /**
   * @param repositoryParam persistencia de ventanas y consulta de
   *   calibraciones vigentes
   * @param clockParam reloj inyectado
   */
  public CalibrationVerificationScheduler(VerificationRepository repositoryParam, Clock clockParam) {
    this.repository = repositoryParam;
    this.clock = clockParam;
  }

  /**
   * Dispara la creación diaria; el cron se configura con {@code
   * llm.calibrations.verification.schedule}.
   */
  @Scheduled(cron = "${llm.calibrations.verification.schedule:0 0 4 * * *}", zone = "UTC")
  public void daily() {
    try {
      int created = scheduleWindows();
      LOG.info("Verificación diaria de calibraciones: {} ventanas nuevas", created);
    } catch (RuntimeException e) {
      LOG.error("No se pudo programar la verificación diaria de calibraciones", e);
    }
  }

  /**
   * Crea la ventana del día para cada calibración vigente que todavía no la
   * tenga. Un fallo en una calibración no impide programar las demás.
   * @return cantidad de ventanas creadas ahora
   */
  public int scheduleWindows() {
    var now = clock.instant();
    String windowKey = WINDOW_KEY_PREFIX + LocalDate.ofInstant(now, ZoneOffset.UTC);
    int created = 0;
    for (var target : repository.findActiveCalibrations()) {
      try {
        var requested = windowFor(target, windowKey, now);
        if (repository.saveWindow(requested).verificationId().equals(requested.verificationId())) {
          created++;
        }
      } catch (RuntimeException e) {
        LOG.error("No se pudo programar la verificación de la calibración {}", target.activationId(), e);
      }
    }
    return created;
  }

  private static CalibrationVerification windowFor(
      VerificationRepository.ActiveActivationOfCourse target, String windowKey,
      java.time.Instant now) {
    return new CalibrationVerification(
        new CalibrationVerification.Identity(UUID.randomUUID(),
            target.courseCohortId(), target.activationId(),
            target.deploymentId(), windowKey),
        new CalibrationVerification.RequestOrigin(
            CalibrationVerification.Origin.SCHEDULED, null, null),
        CalibrationVerification.Status.QUEUED, now);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationOrphanRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationResultPublisher;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Pasa a FAILED las corridas que quedaron en RUNNING sin que nadie las lleve
 * (un redeploy o una caída a mitad de la corrida). Hay un único carril: una
 * huérfana lo dejaría tomado para siempre y el curso vería "calibrando" sin
 * fin. El tope de una corrida es {@code llm.calibration.time-budget-ms}; pasado
 * el doble desde que arrancó, no puede seguir viva. */
@Component
public class CalibrationRunReaper {
  /** Código estable de la falla. */
  public static final String FAILURE_CODE = "CALIBRATION_RUN_ABANDONED";
  /** Detalle seguro que ve el docente. */
  static final String FAILURE_DETAIL =
      "La calibración se interrumpió porque el servicio se reinició o dejó de responder. "
          + "Lanzá una calibración nueva.";
  /** Topes de corrida que se esperan antes de dar una corrida por perdida. */
  static final int BUDGETS_BEFORE_ABANDONED = 2;
  /** Máximo de corridas que se cierran por pasada. */
  private static final int BATCH = 20;
  /** Logger de las corridas cerradas. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationRunReaper.class);

  /** Corridas en ejecución. */
  private final CalibrationOrphanRunPort orphans;
  /** Organización de cada corrida. */
  private final CalibrationRunQueuePort runs;
  /** Cierra la corrida y publica CALIBRATION_RUN_FAILED. */
  private final CalibrationResultPublisher publisher;
  /** Organización de la corrida mientras se cierra. */
  private final OrganizationScopeContext organizations;
  /** Tope de una corrida. */
  private final Duration timeBudget;
  /** Reloj del vencimiento. */
  private final Clock clock;

  /** @param orphansParam corridas en ejecución
   * @param runsParam organización de cada corrida
   * @param publisherParam cierre con evento
   * @param organizationsParam organización de la operación
   * @param timingParam tiempos de la corrida
   * @param clockParam reloj del vencimiento */
  public CalibrationRunReaper(CalibrationOrphanRunPort orphansParam, CalibrationRunQueuePort runsParam,
      CalibrationResultPublisher publisherParam, OrganizationScopeContext organizationsParam,
      CalibrationTimingProperties timingParam, Clock clockParam) {
    this.orphans = orphansParam;
    this.runs = runsParam;
    this.publisher = publisherParam;
    this.organizations = organizationsParam;
    this.timeBudget = timingParam.timeBudget();
    this.clock = clockParam;
  }

  /** Cierra las corridas abandonadas.
   * @return cuántas corridas se cerraron */
  @Scheduled(
      initialDelayString = "${llm.calibrations.reaper-initial-delay-ms:60000}",
      fixedDelayString = "${llm.calibrations.reaper-delay-ms:60000}")
  public int failAbandonedRuns() {
    var cutoff = clock.instant().minus(timeBudget.multipliedBy(BUDGETS_BEFORE_ABANDONED));
    int closed = 0;
    for (var orphan : orphans.findRunningStartedBefore(cutoff, BATCH)) {
      try {
        close(orphan);
        closed++;
      } catch (RuntimeException failure) {
        // No frena a las demás: se reintenta en la próxima pasada.
        LOG.error("No se pudo cerrar la corrida abandonada {} [tipo={}]", orphan.runId(),
            failure.getClass().getSimpleName());
      }
    }
    return closed;
  }

  private void close(CalibrationOrphanRunPort.Orphan orphan) {
    var organization = runs.organizationOfRun(orphan.runId());
    if (organization.isEmpty()) {
      publisher.failAndPublish(orphan.runId(), orphan.courseId(), FAILURE_CODE, FAILURE_DETAIL);
    } else {
      try (var ignored = organizations.bindOrganization(organization.get())) {
        publisher.failAndPublish(orphan.runId(), orphan.courseId(), FAILURE_CODE, FAILURE_DETAIL);
      }
    }
    LOG.warn("Corrida de calibración abandonada pasada a FAILED [corrida={}]", orphan.runId());
  }
}

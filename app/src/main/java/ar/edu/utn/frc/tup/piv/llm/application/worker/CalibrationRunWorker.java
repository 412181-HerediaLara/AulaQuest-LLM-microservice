package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RealCalibrationExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Cola con `SKIP LOCKED` sobre PostgreSQL: dispara corridas de calibración en
 * estado QUEUED. */
@Component
public class CalibrationRunWorker {
  /** Repositorio de corridas de calibración, usado para reclamar el próximo
   * trabajo en cola. */
  private final CalibrationRunRepository runs;
  /** Ejecuta la corrida de calibración ya reclamada. */
  private final RealCalibrationExecutor executor;

  /** @param runsParam repositorio de corridas de calibración
   * @param executorParam ejecutor de la corrida reclamada */
  public CalibrationRunWorker(CalibrationRunRepository runsParam, RealCalibrationExecutor executorParam) {
    this.runs = runsParam;
    this.executor = executorParam;
  }

  /** Reclama la próxima corrida en cola (si hay alguna) y la ejecuta. */
  @Scheduled(fixedDelayString = "${llm.calibrations.dispatch-delay-ms:1000}")
  public void dispatch() {
    runs.claimNextQueued().ifPresent(run -> executor.execute(run.id()));
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Dispara cada hora la expiración por límite de tiempo de las calibraciones
 * activas. */
@Component
public class CalibrationExpirationWorker {
  /** Servicio que detecta y expira calibraciones vencidas. */
  private final CalibrationExpirationService expirations;

  /** @param expirationsParam servicio que detecta y expira calibraciones */
  public CalibrationExpirationWorker(CalibrationExpirationService expirationsParam) {
    this.expirations = expirationsParam;
  }

  /** Expira las calibraciones activas/de plataforma que ya superaron su límite
   * de días. */
  @Scheduled(cron = "0 0 * * * *") // Run every hour
  public void evaluateExpirations() {
    expirations.expireByTimeLimit();
  }
}

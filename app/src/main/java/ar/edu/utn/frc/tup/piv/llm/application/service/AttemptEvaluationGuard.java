package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Propaga al bus un fallo que las fases durables no pudieron conservar.
 * No mantiene conexión ni savepoint mientras se invoca al modelo. */
@Component
public class AttemptEvaluationGuard {
  /** Registrador de los errores inesperados. */
  private final Logger log;

  /** Guarda sin estado para fallos que requieren redelivery. */
  public AttemptEvaluationGuard() {
    log = LoggerFactory.getLogger(AttemptEvaluationGuard.class);
  }

  /** Ejecuta sin transacción exterior; un fallo exige redelivery.
   * @param attempt intento que se está evaluando
   * @param work evaluación del intento */
  public void run(ClosedAttempt attempt, Runnable work) {
    try {
      work.run();
    } catch (RuntimeException failure) {
      log.error("Evaluación sin cierre durable; se requiere redelivery [attemptId={}, tipo={}]",
          attempt.attemptId(), failure.getClass().getSimpleName());
      throw failure;
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrectionRecorded;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Enganche de la deriva (V3): escucha {@link EvaluationCorrectionRecorded}
 * y mide cuando la corrección ya está confirmada. Si la medición falla se
 * registra: medir nunca debe impedir corregir una nota. */
@Component
public class CalibrationDriftListener {
  /** Registro de fallas de la medición. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationDriftListener.class);

  /** Monitor de la deriva. */
  private final CalibrationDriftMonitor monitor;

  /** @param monitorParam monitor de la deriva */
  public CalibrationDriftListener(CalibrationDriftMonitor monitorParam) {
    this.monitor = monitorParam;
  }

  /** @param event corrección ya confirmada */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void onCorrectionRecorded(EvaluationCorrectionRecorded event) {
    try {
      monitor.onCorrection(event.correction());
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo medir la deriva de la corrección {}", event.correction().id(), failure);
    }
  }
}

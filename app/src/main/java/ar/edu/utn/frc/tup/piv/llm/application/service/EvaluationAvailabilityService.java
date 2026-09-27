package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Gates new evaluations; historical completed evaluations are never. */
@Service
public class EvaluationAvailabilityService {
  /** Persistencia del estado de calibración y de la cola de evaluaciones
   * pendientes. */
  private final CalibrationWorkflowService.CalibrationWorkflowStore store;

  /** @param s persistencia del estado de calibración y de la cola */
  public EvaluationAvailabilityService(CalibrationWorkflowService.CalibrationWorkflowStore s) {
    store = s;
  }

  /** Encola la evaluación si el desafío no tiene calibración activa válida.
   * @param attemptId id del intento a evaluar
   * @param challengeId id del desafío del intento
   * @param idempotencyKey clave de idempotencia del encolado
   * @return true si se encoló; false si ya puede evaluarse */
  @Transactional
  public boolean queueWhenUnavailable(UUID attemptId, UUID challengeId, UUID idempotencyKey) {
    if (store.hasValidCalibration(challengeId)) {
      return false;
    }
    store.enqueue(attemptId, challengeId, idempotencyKey);
    return true;
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Gates new evaluations; historical completed evaluations are never. */
@Service
public class EvaluationAvailabilityService {
  /** Persistencia del estado de calibración y de la cola de evaluaciones
   * pendientes. */
  private final CalibrationWorkflowService.CalibrationWorkflowStore store;

  /** Habilita la compuerta de calibración. Apagado por defecto hasta que
   * {@code PendingEvaluationWorker} sea capaz de evaluar las filas encoladas. */
  private final boolean gateEnabled;

  /** @param s persistencia del estado de calibración y de la cola
   * @param gateEnabledParam activa la compuerta; {@code false} por defecto */
  public EvaluationAvailabilityService(
      CalibrationWorkflowService.CalibrationWorkflowStore s,
      @Value("${llm.evaluations.calibration-gate-enabled:false}") boolean gateEnabledParam) {
    store = s;
    gateEnabled = gateEnabledParam;
  }

  /** Encola si no hay calibración activa; retorna falso
   * si compuerta apagada o challengeId es nulo.
   * @param attemptId id del intento a evaluar
   * @param challengeId id del desafío, o null si el evento no lo trae
   * @param idempotencyKey clave de idempotencia del encolado
   * @return true si se encoló; false si ya puede evaluarse */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public boolean queueWhenUnavailable(UUID attemptId, UUID challengeId, UUID idempotencyKey) {
    if (!gateEnabled || challengeId == null) {
      return false;
    }
    if (store.hasValidCalibration(challengeId)) {
      return false;
    }
    store.enqueue(attemptId, challengeId, idempotencyKey);
    return true;
  }
}

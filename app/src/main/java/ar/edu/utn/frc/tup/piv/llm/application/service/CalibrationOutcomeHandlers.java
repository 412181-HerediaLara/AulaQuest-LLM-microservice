package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAutoActivationPort;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Qué hace el ejecutor con el resultado de una corrida al cerrarla: publicarlo, promover el
 * evaluador institucional y, si corresponde, activar la calibración de curso.
 * @param publisher cierra la corrida y publica su resultado en el outbox
 * @param promotion asigna EVALUATOR al modelo que aprueba la calibración institucional
 * @param activation activa sola la calibración de curso aprobada; nulo cuando no hay activación automática */
@Component
public record CalibrationOutcomeHandlers(
    CalibrationResultPublisher publisher,
    CalibratedEvaluatorPromotion promotion,
    CalibrationAutoActivationPort activation) {

  /** Exige el publicador y la promoción; la activación es opcional. */
  public CalibrationOutcomeHandlers {
    Objects.requireNonNull(publisher, "publisher es obligatorio");
    Objects.requireNonNull(promotion, "promotion es obligatorio");
  }
}

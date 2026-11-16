package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAutoActivationPort;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Qué hace el ejecutor con el resultado al cerrar una corrida: publicarlo,
 * promover el evaluador institucional y activar la calibración de curso.
 * @param publisher cierra la corrida y publica su resultado en el outbox
 * @param promotion asigna EVALUATOR al modelo que aprueba la institucional
 * @param activation activa la calibración de curso aprobada; nulo si no hay */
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

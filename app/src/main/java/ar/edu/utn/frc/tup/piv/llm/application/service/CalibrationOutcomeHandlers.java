package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAutoActivationPort;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Qué hace el ejecutor al cerrar una corrida.
 * @param publisher publica el resultado en el outbox
 * @param promotion promueve el evaluador institucional
 * @param activation activa la calibración de curso; nulo si no hay
 * @param challengeActivation activa la de un desafío; nulo si no hay */
@Component
public record CalibrationOutcomeHandlers(
    CalibrationResultPublisher publisher,
    CalibratedEvaluatorPromotion promotion,
    CalibrationAutoActivationPort activation,
    ChallengeRunActivationService challengeActivation) {

  /** Exige el publicador y la promoción; la activación es opcional. */
  @org.springframework.beans.factory.annotation.Autowired
  public CalibrationOutcomeHandlers {
    Objects.requireNonNull(publisher, "publisher es obligatorio");
    Objects.requireNonNull(promotion, "promotion es obligatorio");
  }
}

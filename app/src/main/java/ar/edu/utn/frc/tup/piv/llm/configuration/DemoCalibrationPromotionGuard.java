package ar.edu.utn.frc.tup.piv.llm.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Impide arrancar con el seed demo y la promoción automática del evaluador
 * encendidos a la vez. El Golden Set demo tiene referencias que generó el propio
 * modelo, así que no debe convertirlo en el EVALUATOR de toda la plataforma. */
@Component
@ConditionalOnProperty(prefix = "llm.demo.institutional-calibration", name = "enabled",
    havingValue = "true")
public class DemoCalibrationPromotionGuard {
  /** @param promoteEvaluatorParam si la calibración aprobada reasigna EVALUATOR
   * @throws IllegalStateException si los dos interruptores están encendidos */
  public DemoCalibrationPromotionGuard(
      @Value("${llm.calibrations.promote-evaluator.enabled:false}") boolean promoteEvaluatorParam) {
    if (promoteEvaluatorParam) {
      throw new IllegalStateException(
          "llm.demo.institutional-calibration.enabled y llm.calibrations.promote-evaluator.enabled"
              + " no pueden estar encendidos a la vez: el Golden Set demo no certifica un modelo");
    }
  }
}

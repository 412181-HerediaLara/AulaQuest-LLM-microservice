package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import ar.edu.utn.frc.tup.piv.llm.configuration.OutputTokenCapsConfiguration;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/** La calibración tiene su propio tope de salida (`llm.calibration.max-output-tokens`,
 * porque con el del evaluador se cortaron por longitud 13 de 800 llamadas); el evaluador
 * de intentos conserva `llm.evaluation.max-output-tokens`. Este test fija que no se
 * vuelvan a mezclar. */
class EvaluationOutputCapConsistencyTest {

  @Test
  void evaluatorKeepsItsOwnOutputTokenProperty() {
    assertThat(capExpression("llm.evaluation.max-output-tokens"))
        .contains("llm.evaluation.max-output-tokens:8192");
  }

  @Test
  void generatorDefaultCapFitsAWholeCaseProposal() {
    assertThat(capExpression("llm.generator.max-output-tokens")).contains("llm.generator.max-output-tokens:8192");
  }

  @Test
  void calibrationPolicyDoesNotBindTheEvaluatorProperty() {
    for (Constructor<?> constructor : CalibrationInferencePolicy.class.getDeclaredConstructors()) {
      for (Parameter parameter : constructor.getParameters()) {
        Value value = parameter.getAnnotation(Value.class);
        if (value != null) {
          // El tope de salida de la calibración es propio; sí comparte con el evaluador el de la conversación.
          assertThat(value.value()).doesNotContain("llm.evaluation.max-output-tokens");
        }
      }
    }
  }

  /** Los topes de salida se leen en {@link OutputTokenCapsConfiguration#outputTokenCaps}. */
  private static String capExpression(String property) {
    for (Method method : OutputTokenCapsConfiguration.class.getDeclaredMethods()) {
      for (Parameter parameter : method.getParameters()) {
        Value value = parameter.getAnnotation(Value.class);
        if (value != null && value.value().startsWith("${" + property)) {
          return value.value();
        }
      }
    }
    return fail("No hay un @Value de " + property + " en OutputTokenCapsConfiguration");
  }
}

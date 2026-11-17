package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.LangChain4jModelAdapter;
import java.lang.reflect.Constructor;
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
    assertThat(outputTokensExpression(LangChain4jModelAdapter.class))
        .contains("llm.evaluation.max-output-tokens");
  }

  @Test
  void calibrationPolicyDoesNotBindTheEvaluatorProperty() {
    for (Constructor<?> constructor : CalibrationInferencePolicy.class.getDeclaredConstructors()) {
      for (Parameter parameter : constructor.getParameters()) {
        Value value = parameter.getAnnotation(Value.class);
        if (value != null) {
          assertThat(value.value()).doesNotContain("llm.evaluation");
        }
      }
    }
  }

  private static String outputTokensExpression(Class<?> type) {
    for (Constructor<?> constructor : type.getDeclaredConstructors()) {
      for (Parameter parameter : constructor.getParameters()) {
        Value value = parameter.getAnnotation(Value.class);
        if (value != null && value.value().contains("max-output-tokens")) {
          return value.value();
        }
      }
    }
    fail("No hay un @Value de max-output-tokens en " + type.getSimpleName());
    return null;
  }
}

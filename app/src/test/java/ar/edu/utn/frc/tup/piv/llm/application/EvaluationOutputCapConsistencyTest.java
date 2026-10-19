package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.LangChain4jModelAdapter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Parameter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/** La calibración y el evaluador de intentos tienen que cortar el JSON en el
 * mismo tope: si difieren, un modelo de razonamiento puede reprobar la
 * calibración y responder bien en uso real (o al revés). */
class EvaluationOutputCapConsistencyTest {

  @Test
  void calibrationAndEvaluatorBindTheSameOutputTokenProperty() {
    assertThat(outputTokensExpression(CalibrationInferencePolicy.class))
        .isEqualTo(outputTokensExpression(LangChain4jModelAdapter.class));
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

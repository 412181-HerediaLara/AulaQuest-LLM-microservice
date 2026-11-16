package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeConfiguration;
import java.lang.reflect.Executable;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/** La calibración y el evaluador de intentos tienen que cortar el JSON en el
 * mismo tope: si difieren, un modelo de razonamiento puede reprobar la
 * calibración y responder bien en uso real (o al revés). */
class EvaluationOutputCapConsistencyTest {

  @Test
  void calibrationAndEvaluatorBindTheSameOutputTokenProperty() {
    assertThat(outputTokensExpression(CalibrationInferencePolicy.class))
        .isEqualTo(outputTokensExpression(ProviderRuntimeConfiguration.class));
  }

  private static String outputTokensExpression(Class<?> type) {
    List<Executable> executables = new ArrayList<>(List.of(type.getDeclaredConstructors()));
    executables.addAll(List.of(type.getDeclaredMethods()));
    for (Executable constructor : executables) {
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

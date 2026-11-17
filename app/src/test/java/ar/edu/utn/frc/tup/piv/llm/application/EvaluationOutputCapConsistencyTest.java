package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeConfiguration;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/** La calibración tiene su propio tope de salida (`llm.calibration.max-output-tokens`,
 * porque con el del evaluador se cortaron por longitud 13 de 800 llamadas); el evaluador
 * de intentos conserva `llm.evaluation.max-output-tokens`. Este test fija que no se
 * vuelvan a mezclar. */
class EvaluationOutputCapConsistencyTest {

  @Test
  void evaluatorKeepsItsOwnOutputTokenProperty() {
    assertThat(outputTokensExpression(ProviderRuntimeConfiguration.class))
        .contains("llm.evaluation.max-output-tokens");
  }

  @Test
  void generatorDefaultCapFitsAWholeCaseProposal() {
    assertThat(generatorTokensExpression()).contains("llm.generator.max-output-tokens:8192");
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

  private static String generatorTokensExpression() {
    for (Executable method : executablesOf(ProviderRuntimeConfiguration.class)) {
      for (Parameter parameter : method.getParameters()) {
        Value value = parameter.getAnnotation(Value.class);
        if (value != null && value.value().contains("llm.generator.max-output-tokens")) {
          return value.value();
        }
      }
    }
    return fail("No hay un @Value de llm.generator.max-output-tokens");
  }

  private static String outputTokensExpression(Class<?> type) {
    for (Executable constructor : executablesOf(type)) {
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

  private static List<Executable> executablesOf(Class<?> type) {
    List<Executable> executables = new ArrayList<>(List.of(type.getDeclaredConstructors()));
    executables.addAll(List.of(type.getDeclaredMethods()));
    return executables;
  }
}

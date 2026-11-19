package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import ar.edu.utn.frc.tup.piv.llm.configuration.OutputTokenCapsConfiguration;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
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
    List<Parameter> calibration = new ArrayList<>();
    for (Constructor<?> constructor : CalibrationInferencePolicy.class.getDeclaredConstructors()) {
      calibration.addAll(List.of(constructor.getParameters()));
    }
    List<Parameter> evaluator = new ArrayList<>();
    for (Method method : OutputTokenCapsConfiguration.class.getDeclaredMethods()) {
      evaluator.addAll(List.of(method.getParameters()));
    }

    assertThat(evaluationExpression(calibration, CalibrationInferencePolicy.class))
        .isEqualTo(evaluationExpression(evaluator, OutputTokenCapsConfiguration.class));
  }

  /** La expresión cuyo @Value arranca en la propiedad del evaluador (el tope
   * práctico la usa solo como valor por defecto y no cuenta). */
  private static String evaluationExpression(List<Parameter> parameters, Class<?> owner) {
    for (Parameter parameter : parameters) {
      Value value = parameter.getAnnotation(Value.class);
      if (value != null && value.value().startsWith("${llm.evaluation.max-output-tokens")) {
        return value.value();
      }
    }
    fail("No hay un @Value de llm.evaluation.max-output-tokens en " + owner.getSimpleName());
    return null;
  }
}

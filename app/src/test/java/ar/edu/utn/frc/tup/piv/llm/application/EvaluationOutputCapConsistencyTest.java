package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.OutputTokenCaps;
import ar.edu.utn.frc.tup.piv.llm.configuration.OutputTokenCapsConfiguration;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/** La calibración y el evaluador de intentos tienen que cortar el JSON en el
 * mismo tope: si difieren, un modelo de razonamiento puede reprobar la
 * calibración y responder bien en uso real (o al revés). El tope del
 * evaluador llega a {@code LangChain4jModelAdapter} por {@link OutputTokenCaps}. */
class EvaluationOutputCapConsistencyTest {

  @Test
  void calibrationAndEvaluatorBindTheSameOutputTokenProperty() {
    assertThat(calibrationExpression()).isEqualTo(evaluatorCapExpression());
  }

  private static String calibrationExpression() {
    for (Constructor<?> constructor : CalibrationInferencePolicy.class.getDeclaredConstructors()) {
      for (Parameter parameter : constructor.getParameters()) {
        Value value = parameter.getAnnotation(Value.class);
        if (value != null && value.value().contains("max-output-tokens")) {
          return value.value();
        }
      }
    }
    fail("No hay un @Value de max-output-tokens en CalibrationInferencePolicy");
    return null;
  }

  /** El bean arma {@link OutputTokenCaps} con sus parámetros en el orden del record. */
  private static String evaluatorCapExpression() {
    int evaluator = evaluatorComponentIndex();
    for (Method method : OutputTokenCapsConfiguration.class.getDeclaredMethods()) {
      if (method.getReturnType() == OutputTokenCaps.class) {
        Value value = method.getParameters()[evaluator].getAnnotation(Value.class);
        assertThat(value).as("@Value del tope del evaluador").isNotNull();
        return value.value();
      }
    }
    fail("No hay un bean de OutputTokenCaps en OutputTokenCapsConfiguration");
    return null;
  }

  private static int evaluatorComponentIndex() {
    RecordComponent[] components = OutputTokenCaps.class.getRecordComponents();
    for (int i = 0; i < components.length; i++) {
      if ("evaluator".equals(components[i].getName())) {
        return i;
      }
    }
    fail("OutputTokenCaps no tiene el componente evaluator");
    return -1;
  }
}

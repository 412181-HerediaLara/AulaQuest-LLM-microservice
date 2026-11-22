package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import ar.edu.utn.frc.tup.piv.llm.configuration.OutputTokenCapsConfiguration;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/** La calibración tiene su propio tope de salida (`llm.calibration.max-output-tokens`,
 * porque con el del evaluador se cortaron por longitud 13 de 800 llamadas); el evaluador
 * de intentos conserva `llm.evaluation.max-output-tokens`. Por defecto (si nadie define el
 * de la calibración) toma el del evaluador, como en develop; si se define, manda el propio.
 * Se resuelve contra el application.yml real con el motor de placeholders de Spring. */
class EvaluationOutputCapConsistencyTest {

  private static final String CALIBRATION = "llm.calibration.max-output-tokens";
  private static final String EVALUATOR = "llm.evaluation.max-output-tokens";

  @Test
  void evaluatorKeepsItsOwnOutputTokenProperty() {
    assertThat(capExpression(EVALUATOR)).contains("llm.evaluation.max-output-tokens:8192");
  }

  @Test
  void generatorDefaultCapFitsAWholeCaseProposal() {
    assertThat(capExpression("llm.generator.max-output-tokens")).contains("llm.generator.max-output-tokens:8192");
  }

  /** Intención de develop: si nadie define el tope de la calibración, usa el del evaluador. */
  @Test
  void calibrationDefaultsToTheEvaluatorOutputTokenWhenNobodyDefinesItsOwn() {
    assertThat(appEnvironment(Map.of(EVALUATOR, "3000")).getProperty(CALIBRATION)).isEqualTo("3000");
  }

  /** Intención propia: si se define el tope de la calibración, manda el propio. */
  @Test
  void calibrationOwnOutputTokenPropertyWinsOverTheEvaluatorOne() {
    assertThat(appEnvironment(Map.of(EVALUATOR, "3000", CALIBRATION, "4096")).getProperty(CALIBRATION))
        .isEqualTo("4096");
  }

  /** El application.yml declara el respaldo en el tope del evaluador, no un valor fijo. */
  @Test
  void applicationYmlFallsBackToTheEvaluatorOutputTokenProperty() {
    assertThat(appEnvironment(Map.of()).getProperty("llm.calibration.max-output-tokens"))
        .isEqualTo("8192");
    assertThat(appEnvironment(Map.of(EVALUATOR, "2500")).getProperty(CALIBRATION)).isEqualTo("2500");
  }

  /** Propiedades del application.yml real, con los valores de la aplicación encima. */
  private static StandardEnvironment appEnvironment(Map<String, Object> overrides) {
    YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
    yaml.setResources(new ClassPathResource("application.yml"));
    Properties application = yaml.getObject();
    if (application == null) {
      return fail("No se pudo leer application.yml");
    }
    StandardEnvironment environment = new StandardEnvironment();
    environment.getPropertySources().addLast(new PropertiesPropertySource("application.yml", application));
    environment.getPropertySources().addFirst(new MapPropertySource("overrides", overrides));
    return environment;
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

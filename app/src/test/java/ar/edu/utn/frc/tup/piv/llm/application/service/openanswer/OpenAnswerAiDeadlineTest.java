package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** LLM-EP12-H02: el plazo del camino con IA y su validación al arrancar. */
class OpenAnswerAiDeadlineTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(20);

  private static OpenAnswerAiProperties properties(
      boolean enabled, Duration deadline, Duration judgeMinTime) {
    return new OpenAnswerAiProperties(
        enabled, 0.85, 0.6, 0.8, TIMEOUT, deadline, judgeMinTime, null);
  }

  @EnableConfigurationProperties(OpenAnswerAiProperties.class)
  static class Props { }

  private static ApplicationContextRunner fromTheApplicationYml() {
    return new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Props.class);
  }

  // Lee el application.yml real: los valores por defecto, y que con el camino encendido arranca.
  @Test
  void theApplicationYmlBindsValidDefaults() {
    fromTheApplicationYml()
        .withPropertyValues("llm.open-answer.ai.enabled=true")
        .run(context -> {
          var bound = context.getBean(OpenAnswerAiProperties.class);

          assertThat(bound.deadline()).isEqualTo(Duration.ofSeconds(15));
          assertThat(bound.judgeMinTime()).isEqualTo(Duration.ofSeconds(2));
          assertThat(bound.deadline()).isLessThan(OpenAnswerAiProperties.API_GATEWAY_CUT);
        });
  }

  // Con el camino encendido, un plazo de 25 s en la configuración impide arrancar.
  @Test
  void aDeadlineAtTheGatewayCutInTheConfigurationStopsStartup() {
    fromTheApplicationYml()
        .withPropertyValues("llm.open-answer.ai.enabled=true", "llm.open-answer.ai.deadline=25s")
        .run(context -> assertThat(context).hasFailed());
  }

  // Tiene que quedar por debajo de los 25 s del API Gateway: igual o más, no arranca.
  @ParameterizedTest
  @ValueSource(longs = {25_000, 30_000, 0, -1})
  void aDeadlineOutsideTheGatewayCutStopsStartup(long millis) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> properties(true, Duration.ofMillis(millis), Duration.ZERO))
        .withMessageContaining("deadline");
  }

  @Test
  void aMissingDeadlineStopsStartup() {
    assertThatIllegalArgumentException().isThrownBy(() -> properties(true, null, Duration.ZERO));
  }

  // El mínimo del juez entra en el plazo; cero significa "mientras quede algo".
  @Test
  void theJudgeMinimumMustFitInTheDeadline() {
    Duration deadline = Duration.ofSeconds(15);

    assertThat(properties(true, deadline, Duration.ZERO).judgeMinTime()).isZero();
    assertThatIllegalArgumentException().isThrownBy(() -> properties(true, deadline, deadline))
        .withMessageContaining("judge-min-time");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> properties(true, deadline, Duration.ofMillis(-1)));
    assertThatIllegalArgumentException().isThrownBy(() -> properties(true, deadline, null));
  }

  // Con el camino apagado no se valida: el plazo no se usa.
  @Test
  void withTheAiPathOffNothingIsValidated() {
    assertThat(properties(false, null, null).deadline()).isNull();
  }

  @Test
  void theDeadlineCountsDownAndNeverGoesNegative() {
    var clock = new AtomicLong(1_000);
    var deadline = AiPathDeadline.start(Duration.ofSeconds(3), clock::get);

    assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(3));
    clock.addAndGet(Duration.ofMillis(1_200).toNanos());
    assertThat(deadline.remaining()).isEqualTo(Duration.ofMillis(1_800));
    clock.addAndGet(Duration.ofSeconds(5).toNanos());
    assertThat(deadline.remaining()).isZero();
  }

  // Un reloj que vuelve atrás no agranda el plazo.
  @Test
  void aClockGoingBackDoesNotExtendTheDeadline() {
    var clock = new AtomicLong(10_000);
    var deadline = AiPathDeadline.start(Duration.ofSeconds(3), clock::get);

    clock.set(0);

    assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(3));
  }
}

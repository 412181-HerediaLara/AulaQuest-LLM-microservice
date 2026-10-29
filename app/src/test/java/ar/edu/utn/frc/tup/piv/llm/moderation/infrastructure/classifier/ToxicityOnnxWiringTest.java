package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Registro por configuración del clasificador de toxicidad: cuándo existe, cuándo
 * avisa y que el YAML llega bien a sus parámetros. */
@ExtendWith(OutputCaptureExtension.class)
class ToxicityOnnxWiringTest {

  private static final String PREFIX = "llm.moderation.classifiers.onnx-toxicity.";
  private static final String SECRET = "sk-onnx-wiring-secret";

  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withUserConfiguration(ToxicityOnnxAdapter.class, ToxicityOnnxMissingKeyWarning.class);

  @Test
  void itIsOffByDefault() {
    runner.run(context -> {
      assertThat(context).doesNotHaveBean(ToxicityOnnxAdapter.class);
      assertThat(context).doesNotHaveBean(ToxicityOnnxMissingKeyWarning.class);
    });
  }

  @Test
  void enabledWithAKeyItRegistersAndTakesTheYamlParameters() {
    runner
        .withPropertyValues(
            PREFIX + "enabled=true",
            PREFIX + "api-key=" + SECRET,
            PREFIX + "base-url=https://tpi-llm-toxicity.example.azurecontainerapps.io",
            PREFIX + "score-mode=GLOBAL_TOXICITY",
            PREFIX + "flag-floor=0.25")
        .run(context -> {
          assertThat(context).hasSingleBean(ToxicityOnnxAdapter.class);
          assertThat(context).doesNotHaveBean(ToxicityOnnxMissingKeyWarning.class);
          ToxicityOnnxAdapter adapter = context.getBean(ToxicityOnnxAdapter.class);
          assertThat(adapter.providerId()).isEqualTo(ToxicityOnnxAdapter.PROVIDER);
          assertThat(adapter.config()).hasValueSatisfying(config -> {
            assertThat(config.model()).isEqualTo("multilingual-toxicity-small");
            assertThat(config.fingerprint()).isEqualTo("GLOBAL_TOXICITY|0.25");
          });
        });
  }

  @Test
  void withAMeterRegistryTheUnauthorizedCounterIsRegistered() {
    runner
        .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
        .withPropertyValues(
            PREFIX + "enabled=true",
            PREFIX + "api-key=" + SECRET,
            PREFIX + "base-url=https://tpi-llm-toxicity.example.azurecontainerapps.io")
        .run(context -> assertThat(context.getBean(MeterRegistry.class)
            .find(ToxicityOnnxAdapter.UNAUTHORIZED_METRIC)
            .tag("provider", ToxicityOnnxAdapter.PROVIDER)
            .counter()).isNotNull());
  }

  @Test
  void enabledWithoutAKeyItIsNotRegisteredAndWarnsWithoutTheKey(CapturedOutput output) {
    runner
        .withPropertyValues(PREFIX + "enabled=true", PREFIX + "api-key=  ")
        .run(context -> {
          assertThat(context).doesNotHaveBean(ToxicityOnnxAdapter.class);
          assertThat(context).hasSingleBean(ToxicityOnnxMissingKeyWarning.class);
        });
    assertThat(output).contains("falta la API key");
  }

  @Test
  void anHttpUrlToARemoteHostStopsTheStartupInsteadOfSendingTheKeyInClear(CapturedOutput output) {
    runner
        .withPropertyValues(
            PREFIX + "enabled=true",
            PREFIX + "api-key=" + SECRET,
            PREFIX + "base-url=http://tpi-llm-toxicity.example.azurecontainerapps.io")
        .run(context -> {
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("HTTPS");
        });
    assertThat(output).doesNotContain(SECRET);
  }

  @Test
  void theDemoProfileNeverRegistersIt() {
    runner
        .withPropertyValues(
            "spring.profiles.active=demo",
            PREFIX + "enabled=true",
            PREFIX + "api-key=" + SECRET,
            PREFIX + "base-url=https://tpi-llm-toxicity.example.azurecontainerapps.io")
        .run(context -> assertThat(context).doesNotHaveBean(ToxicityOnnxAdapter.class));
  }
}

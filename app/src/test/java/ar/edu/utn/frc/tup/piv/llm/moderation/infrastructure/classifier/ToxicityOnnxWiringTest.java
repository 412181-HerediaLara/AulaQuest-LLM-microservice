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
      .withUserConfiguration(
          ToxicityOnnxConfig.class, ToxicityOnnxAdapter.class, ToxicityOnnxMissingKeyWarning.class,
          ToxicityOnnxUnsafeUrlWarning.class);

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
  void aKeyWithASingleQuoteDoesNotBreakTheStartup() {
    runner
        .withPropertyValues(
            PREFIX + "enabled=true",
            PREFIX + "api-key=ab'cd",
            PREFIX + "base-url=https://tpi-llm-toxicity.example.azurecontainerapps.io")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(ToxicityOnnxAdapter.class);
        });
  }

  @Test
  void aUrlWithASingleQuoteDoesNotBreakTheStartup() {
    runner
        .withPropertyValues(
            PREFIX + "enabled=true", PREFIX + "api-key=" + SECRET, PREFIX + "base-url=https://x.example/a'b")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(ToxicityOnnxAdapter.class);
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
  void anUnsafeOrMissingUrlIsNotRegisteredWarnsAndTheServiceStillStarts(CapturedOutput output) {
    for (String url : new String[] {"http://tpi-llm-toxicity.example.azurecontainerapps.io", ""}) {
      runner
          .withPropertyValues(PREFIX + "enabled=true", PREFIX + "api-key=" + SECRET, PREFIX + "base-url=" + url)
          .run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ToxicityOnnxAdapter.class);
            assertThat(context).hasSingleBean(ToxicityOnnxUnsafeUrlWarning.class);
          });
    }
    assertThat(output).contains("no es HTTPS").doesNotContain(SECRET);
  }

  @Test
  void aMisspelledScoreModeOrFloorFallsBackToTheDefaultsInsteadOfFailing(CapturedOutput output) {
    runner
        .withPropertyValues(
            PREFIX + "enabled=true",
            PREFIX + "api-key=" + SECRET,
            PREFIX + "base-url=https://tpi-llm-toxicity.example.azurecontainerapps.io",
            PREFIX + "score-mode=por-categoria",
            PREFIX + "flag-floor=mucho")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context.getBean(ToxicityOnnxAdapter.class).config())
              .hasValueSatisfying(config -> assertThat(config.fingerprint()).isEqualTo("CATEGORY_MAX|0.1"));
        });
    assertThat(output).contains("score-mode").contains("flag-floor");
  }

  @Test
  void aLowercaseModeAndADecimalCommaAreAccepted() {
    runner
        .withPropertyValues(
            PREFIX + "enabled=true",
            PREFIX + "api-key=" + SECRET,
            PREFIX + "base-url=https://tpi-llm-toxicity.example.azurecontainerapps.io",
            PREFIX + "score-mode=global_toxicity",
            PREFIX + "flag-floor=0,25")
        .run(context -> assertThat(context.getBean(ToxicityOnnxAdapter.class).config())
            .hasValueSatisfying(config -> assertThat(config.fingerprint()).isEqualTo("GLOBAL_TOXICITY|0.25")));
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

package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AuthoringJobPropertiesTest {

  @Test
  void withoutConfigurationThePlanDefaultsApply() {
    var properties = new AuthoringJobProperties();

    assertThat(properties.getMaxConcurrentJobsPerCohort()).isEqualTo(3);
    assertThat(properties.getOperationTimeout()).isEqualTo(Duration.ofMinutes(2));
    assertThat(properties.getMaxRetries()).isEqualTo(3);
    assertThat(properties.maxAttempts()).isEqualTo(3);
    assertThat(properties.getRetryBackoffBase()).isEqualTo(Duration.ofSeconds(1));
    assertThat(properties.getRetryBackoffMax()).isEqualTo(Duration.ofSeconds(30));
    assertThat(properties.isRetryJitter()).isTrue();
  }

  @Test
  void bindsFromTheLlmAuthoringPrefixWithKebabCaseKeys() {
    var source =
        new MapConfigurationPropertySource(
            Map.of(
                "llm.authoring.max-concurrent-jobs-per-cohort", "4",
                "llm.authoring.operation-timeout", "PT45S",
                "llm.authoring.max-retries", "2",
                "llm.authoring.retry-backoff-base", "PT2S",
                "llm.authoring.retry-backoff-max", "PT20S",
                "llm.authoring.retry-jitter", "false"));

    var properties =
        new Binder(source)
            .bind("llm.authoring", Bindable.of(AuthoringJobProperties.class))
            .get();

    assertThat(properties.getMaxConcurrentJobsPerCohort()).isEqualTo(4);
    assertThat(properties.getOperationTimeout()).isEqualTo(Duration.ofSeconds(45));
    assertThat(properties.maxAttempts()).isEqualTo(2);
    assertThat(properties.getRetryBackoffBase()).isEqualTo(Duration.ofSeconds(2));
    assertThat(properties.getRetryBackoffMax()).isEqualTo(Duration.ofSeconds(20));
    assertThat(properties.isRetryJitter()).isFalse();
  }

  @Test
  void theApplicationYmlDeclaresTheSamePlanDefaults() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Props.class)
        .run(
            context -> {
              var properties = context.getBean(AuthoringJobProperties.class);
              assertThat(properties.getMaxConcurrentJobsPerCohort()).isEqualTo(3);
              assertThat(properties.getOperationTimeout()).isEqualTo(Duration.ofMinutes(2));
              assertThat(properties.maxAttempts()).isEqualTo(3);
              assertThat(properties.getRetryBackoffBase()).isEqualTo(Duration.ofSeconds(1));
              assertThat(properties.getRetryBackoffMax()).isEqualTo(Duration.ofSeconds(30));
              assertThat(properties.isRetryJitter()).isTrue();
            });
  }

  @EnableConfigurationProperties(AuthoringJobProperties.class)
  static class Props { }
}

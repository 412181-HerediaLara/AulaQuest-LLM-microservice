package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class GenerationJobPropertiesTest {

  @Test
  void theDefaultsAreThreeAttemptsThirtySecondsAndTenMinutes() {
    var properties = new GenerationJobProperties();

    var policy = properties.retryPolicy();

    assertThat(policy.maxAttempts()).isEqualTo(3);
    assertThat(policy.baseDelay()).isEqualTo(Duration.ofSeconds(30));
    assertThat(policy.maxRunning()).isEqualTo(Duration.ofMinutes(10));
    assertThat(properties.getSimulatedDelay()).isEqualTo(Duration.ZERO);
  }

  @Test
  void everyValueCanBeConfigured() {
    var properties = new GenerationJobProperties();
    properties.setMaxAttempts(5);
    properties.setRetryDelay(Duration.ofSeconds(2));
    properties.setMaxRunning(Duration.ofMinutes(1));
    properties.setSimulatedDelay(Duration.ofSeconds(3));

    var policy = properties.retryPolicy();

    assertThat(policy.maxAttempts()).isEqualTo(5);
    assertThat(policy.baseDelay()).isEqualTo(Duration.ofSeconds(2));
    assertThat(policy.maxRunning()).isEqualTo(Duration.ofMinutes(1));
    assertThat(properties.getSimulatedDelay()).isEqualTo(Duration.ofSeconds(3));
  }

  @Test
  void theDailyQuotaIsThreeByDefaultAndCanBeRaisedForADemo() {
    var properties = new GenerationJobProperties();
    assertThat(properties.dailyQuota().limit()).isEqualTo(3);

    properties.setDailyQuota(100);
    assertThat(properties.getDailyQuota()).isEqualTo(100);

    assertThat(properties.dailyQuota().limit()).isEqualTo(100);
  }

  @Test
  void aDailyQuotaBelowOneIsRejected() {
    var properties = new GenerationJobProperties();
    properties.setDailyQuota(0);

    assertThatThrownBy(properties::dailyQuota).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theProducerIsSimulatedByDefaultAndCanBeSwitchedToReal() {
    var properties = new GenerationJobProperties();
    assertThat(properties.getProducer()).isEqualTo("simulated");

    properties.setProducer("real");

    assertThat(properties.getProducer()).isEqualTo("real");
  }

  @Test
  void anIncoherentConfigurationIsRejected() {
    var properties = new GenerationJobProperties();
    properties.setMaxAttempts(0);

    assertThatThrownBy(properties::retryPolicy).isInstanceOf(IllegalArgumentException.class);
  }
}

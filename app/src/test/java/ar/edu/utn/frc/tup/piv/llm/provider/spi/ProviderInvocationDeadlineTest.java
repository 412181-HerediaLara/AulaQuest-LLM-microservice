package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ProviderInvocationDeadlineTest {
  private static final InferenceSettings SETTINGS = new InferenceSettings(
      "runtime-v2", null, null, null, null, false, 512);

  @Test
  void contextualTimeoutUsesTheSmallerPositiveRemainingDuration() {
    var invocation = new ProviderInvocation("model", "prompt", SETTINGS,
        Duration.ofSeconds(2), () -> Duration.ofMillis(400), false);

    assertThat(invocation.effectiveTimeout()).isEqualTo(Duration.ofMillis(400));
    assertThat(invocation.providerRetriesAllowed()).isFalse();
  }

  @Test
  void subMillisecondBalanceStopsBeforeTheSdk() {
    var invocation = new ProviderInvocation("model", "prompt", SETTINGS,
        Duration.ofSeconds(2), () -> Duration.ofNanos(999_999), false);

    assertThatThrownBy(invocation::effectiveTimeout)
        .isInstanceOf(InvocationDeadlineExceededException.class);
  }

  @Test
  void legacyInvocationKeepsItsConfiguredTimeoutAndRetryDefault() {
    var invocation = new ProviderInvocation("model", "prompt", SETTINGS, Duration.ofSeconds(2));

    assertThat(invocation.effectiveTimeout()).isEqualTo(Duration.ofSeconds(2));
    assertThat(invocation.providerRetriesAllowed()).isTrue();
  }
}

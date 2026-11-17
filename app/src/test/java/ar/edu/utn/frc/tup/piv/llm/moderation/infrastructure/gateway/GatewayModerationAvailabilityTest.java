package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** El breaker del gateway como única fuente de disponibilidad de moderación. */
class GatewayModerationAvailabilityTest {

  private final GatewayExecutor executor = mock(GatewayExecutor.class);

  private GatewayModerationAvailability availability() {
    return new GatewayModerationAvailability(executor, null);
  }

  @Test
  void aProviderWithoutBreakerIsAvailableAndShownClosed() {
    when(executor.breakerState("groq-moderation")).thenReturn(Optional.empty());

    assertThat(availability().isAvailable("llama-guard")).isTrue();
    assertThat(availability().breakerState("llama-guard")).isEqualTo("CLOSED");
  }

  @Test
  void onlyAnOpenBreakerMakesTheProviderUnavailable() {
    when(executor.breakerState("groq-moderation")).thenReturn(Optional.of(State.OPEN));
    when(executor.breakerState("openai-moderation")).thenReturn(Optional.of(State.HALF_OPEN));

    assertThat(availability().isAvailable("llama-guard")).isFalse();
    assertThat(availability().breakerState("llama-guard")).isEqualTo("OPEN");
    assertThat(availability().isAvailable("omni-moderation")).isTrue();
    assertThat(availability().breakerState("omni-moderation")).isEqualTo("HALF_OPEN");
  }

  @Test
  void anUnmappedIdAsksForItsOwnKeyAndNeverForAnotherProvidersBreaker() {
    when(executor.breakerState("groq-moderation")).thenReturn(Optional.of(State.OPEN));
    when(executor.breakerState("custom-moderation")).thenReturn(Optional.empty());

    assertThat(availability().isAvailable("custom")).isTrue();
    verify(executor).breakerState("custom-moderation");
  }

  @Test
  void publishesTheBreakerStateGaugeForEachKnownProvider() {
    when(executor.breakerState("groq-moderation")).thenReturn(Optional.of(State.OPEN));
    when(executor.breakerState("openai-moderation")).thenReturn(Optional.empty());
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    GatewayModerationAvailability availability = new GatewayModerationAvailability(executor, registry);

    assertThat(availability).isNotNull();
    assertThat(registry.get("llm.moderation.breaker.state").tag("provider", "llama-guard").gauge().value())
        .isEqualTo(2.0);
    assertThat(registry.get("llm.moderation.breaker.state").tag("provider", "omni-moderation").gauge().value())
        .isZero();
  }

  @Test
  void theGaugeRanksEachStateAsTheLegacyMetricDid() {
    State[] states = {State.CLOSED, State.HALF_OPEN, State.OPEN, State.FORCED_OPEN};
    double[] ranks = {0, 1, 2, 3};
    for (int i = 0; i < states.length; i++) {
      when(executor.breakerState("groq-moderation")).thenReturn(Optional.of(states[i]));
      SimpleMeterRegistry registry = new SimpleMeterRegistry();
      // Micrometer guarda el objeto con referencia débil: hay que retenerlo mientras se lee.
      var kept = new GatewayModerationAvailability(executor, registry);

      assertThat(registry.get("llm.moderation.breaker.state").tag("provider", "llama-guard").gauge().value())
          .isEqualTo(ranks[i]);
      assertThat(kept).isNotNull();
    }
  }

  /** Consultar la disponibilidad no consume el permiso de prueba de HALF_OPEN. */
  @Test
  void askingNeverConsumesTheHalfOpenProbePermit() throws InterruptedException {
    GatewayPolicy policy = new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofMillis(100));
    GatewayExecutor real = new GatewayExecutor(policy, new GatewayBudget(), new GatewayUsageLog());
    GatewayModerationAvailability availability = new GatewayModerationAvailability(real, null);
    for (int i = 0; i < 2; i++) {
      try {
        real.run(spec(() -> {
          throw new IllegalStateException("down");
        }));
      } catch (IllegalStateException expected) {
        // cuenta contra el breaker
      }
    }
    assertThat(availability.isAvailable("llama-guard")).isFalse();

    Thread.sleep(600);

    for (int i = 0; i < 5; i++) {
      assertThat(availability.isAvailable("llama-guard")).isTrue();
    }
    assertThat(real.run(spec(() -> "ok"))).isEqualTo("ok");
    assertThat(availability.breakerState("llama-guard")).isEqualTo("CLOSED");
  }

  private static GatewayExecutor.Spec<String> spec(Supplier<String> call) {
    return new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.SOCIAL_MODERATION, "groq-moderation", "m"),
        new GatewayExecutor.Execution<>(1, Duration.ofSeconds(1),
            new GatewayExecutor.Callbacks<String>(call, null, text -> { })),
        new GatewayExecutor.FailurePolicy("t", "f", ModelTimeoutException::new, false));
  }
}

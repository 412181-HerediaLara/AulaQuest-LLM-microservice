package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Estado de solo lectura de los breakers por proveedor (lo usa la disponibilidad de moderación). */
class ProviderBreakersStateTest {

  private static final Duration OPEN_WAIT = Duration.ofSeconds(30);
  private static final GatewayPolicy POLICY = new GatewayPolicy(1, Duration.ZERO, 2, 50f, OPEN_WAIT);

  private final MutableClock clock = new MutableClock();
  private final ProviderBreakers breakers = new ProviderBreakers(POLICY, clock);

  private void fail(String provider, int times) {
    CircuitBreaker breaker = breakers.of(provider);
    for (int i = 0; i < times; i++) {
      breaker.tryAcquirePermission();
      breaker.onError(1, TimeUnit.MILLISECONDS, new IllegalStateException("down"));
    }
  }

  @Test
  void aProviderWithoutBreakerHasNoStateAndAskingDoesNotCreateOne() {
    assertThat(breakers.stateOf("groq-moderation")).isEmpty();
    assertThat(breakers.stateOf("groq-moderation")).isEmpty();
  }

  @Test
  void reportsClosedAndThenOpenAfterEnoughFailures() {
    breakers.of("groq-moderation");
    assertThat(breakers.stateOf("groq-moderation")).contains(State.CLOSED);

    fail("groq-moderation", 2);

    assertThat(breakers.stateOf("groq-moderation")).contains(State.OPEN);
    assertThat(breakers.stateOf("openai-moderation")).isEmpty();
  }

  /** resilience4j pasa de OPEN a HALF_OPEN recién al pedir permiso: sin esto el Round Robin nunca volvería a probarlo. */
  @Test
  void anOpenBreakerWhoseWaitElapsedReportsHalfOpenSoTheNextCallCanProbe() {
    fail("groq-moderation", 2);
    clock.advance(OPEN_WAIT.minusSeconds(1));
    assertThat(breakers.stateOf("groq-moderation")).contains(State.OPEN);

    clock.advance(Duration.ofSeconds(1));

    assertThat(breakers.stateOf("groq-moderation")).contains(State.HALF_OPEN);
  }

  /** Con el reloj real: tras la espera el breaker acepta la prueba y, si sale bien, vuelve a CLOSED. */
  @Test
  void afterTheRealWaitTheProbeIsAcceptedAndSuccessClosesTheBreaker() throws InterruptedException {
    ProviderBreakers real =
        new ProviderBreakers(new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofMillis(60)));
    CircuitBreaker breaker = real.of("groq-moderation");
    for (int i = 0; i < 2; i++) {
      breaker.tryAcquirePermission();
      breaker.onError(1, TimeUnit.MILLISECONDS, new IllegalStateException("down"));
    }
    assertThat(real.stateOf("groq-moderation")).contains(State.OPEN);

    Thread.sleep(500);

    assertThat(real.stateOf("groq-moderation")).contains(State.HALF_OPEN);
    assertThat(breaker.tryAcquirePermission()).isTrue();
    breaker.onSuccess(1, TimeUnit.MILLISECONDS);
    assertThat(real.stateOf("groq-moderation")).contains(State.CLOSED);
    Thread.sleep(500);
    assertThat(real.stateOf("groq-moderation")).contains(State.CLOSED);
  }

  @Test
  void executorExposesTheStateByLowercasedProviderAndIgnoresDisabledBreakers() {
    GatewayExecutor executor = new GatewayExecutor(POLICY, new GatewayBudget(), new GatewayUsageLog(), breakers);
    fail("groq-moderation", 2);

    assertThat(executor.breakerState("Groq-Moderation")).contains(State.OPEN);
    assertThat(executor.breakerState("nunca-llamado")).isEmpty();
    assertThat(executor.breakerState(null)).isEmpty();
    assertThat(GatewayExecutor.disabled().breakerState("groq-moderation")).isEmpty();
  }

  /** Reloj controlable para no dormir 30 s. */
  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-10-14T12:00:00Z");

    void advance(Duration amount) {
      now = now.plus(amount);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}

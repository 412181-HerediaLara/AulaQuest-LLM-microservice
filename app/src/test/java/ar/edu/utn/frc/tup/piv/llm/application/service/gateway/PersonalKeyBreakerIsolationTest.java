package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** La falla de la key de un docente no abre el breaker de la plataforma: la clave del breaker incluye la key. */
class PersonalKeyBreakerIsolationTest {
  private static final GatewayPolicy POLICY = new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofSeconds(30));
  private static final UUID PERSONAL = UUID.randomUUID();
  private static final UUID PLATFORM = UUID.randomUUID();

  private final ProviderBreakers breakers = new ProviderBreakers(POLICY, Clock.systemUTC());

  @Test
  void aFailingPersonalKeyDoesNotOpenThePlatformBreakerOfTheSameProviderAndFunction() {
    for (ModelFunction function : ModelFunction.values()) {
      var personal = new GatewayExecutor.Target(function, "groq", "m", PERSONAL, "rev-1");
      var platform = new GatewayExecutor.Target(function, "groq", "m", PLATFORM, "rev-9");

      fail(personal, 4);

      assertThat(breakers.stateOf(personal.breakerKey())).as(function.name()).contains(State.OPEN);
      assertThat(breakers.stateOf(platform.breakerKey()).orElse(State.CLOSED)).as(function.name()).isEqualTo(State.CLOSED);
      assertThat(breakers.of(platform.breakerKey()).tryAcquirePermission()).as(function.name()).isTrue();
    }
  }

  @Test
  void aRotatedPersonalKeyStartsWithAClosedBreaker() {
    var before = new GatewayExecutor.Target(ModelFunction.AGENT, "groq", "m", PERSONAL, "rev-1");
    var rotated = new GatewayExecutor.Target(ModelFunction.AGENT, "groq", "m", PERSONAL, "rev-2");

    fail(before, 4);

    assertThat(breakers.stateOf(before.breakerKey())).contains(State.OPEN);
    assertThat(breakers.stateOf(rotated.breakerKey())).isEmpty();
  }

  @Test
  void theAgentAndThePracticalGraderKeepTheirOwnBreakerEvenOnTheSamePersonalKey() {
    var agent = new GatewayExecutor.Target(ModelFunction.AGENT, "groq", "m", PERSONAL, "rev-1");
    var tutor = new GatewayExecutor.Target(ModelFunction.TUTOR, "groq", "m", PERSONAL, "rev-1");
    var grader = new GatewayExecutor.Target(ModelFunction.PRACTICAL_GRADER, "groq", "m", PERSONAL, "rev-1");

    fail(tutor, 4);

    assertThat(agent.breakerKey()).endsWith("|agent").isNotEqualTo(tutor.breakerKey());
    assertThat(grader.breakerKey()).endsWith("|practical_grader");
    assertThat(breakers.stateOf(agent.breakerKey())).isEmpty();
    assertThat(breakers.stateOf(grader.breakerKey())).isEmpty();
  }

  private void fail(GatewayExecutor.Target target, int times) {
    CircuitBreaker breaker = breakers.of(target.breakerKey());
    for (int i = 0; i < times; i++) {
      breaker.tryAcquirePermission();
      breaker.onError(1, TimeUnit.MILLISECONDS, new IllegalStateException("down"));
    }
  }
}

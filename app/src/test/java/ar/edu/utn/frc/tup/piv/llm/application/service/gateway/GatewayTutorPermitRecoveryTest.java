package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** La reserva local se recupera en los dos caminos del gateway del tutor. */
class GatewayTutorPermitRecoveryTest {
  private static final String PROVIDER = "fixture";
  private static final GatewayPolicy POLICY =
      new GatewayPolicy(1, Duration.ZERO, 2, 50, Duration.ofMinutes(1));
  private final GatewayBudgetPort policies = mock(GatewayBudgetPort.class);
  private final GatewayBudget budget = new GatewayBudget(Clock.systemUTC(), policies);
  private final GatewayUsageLog usage = new GatewayUsageLog();
  private final CircuitBreaker breaker = mock(CircuitBreaker.class);
  private final ProviderBreakers breakers = mock(ProviderBreakers.class);
  private final GatewayExecutor executor = new GatewayExecutor(POLICY, budget, usage, breakers);
  private final AtomicInteger dispatched = new AtomicInteger();

  @BeforeEach
  void setup() {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limit(1, 1000)));
    when(breakers.of(PROVIDER)).thenReturn(breaker);
    when(breaker.tryAcquirePermission()).thenReturn(true);
  }

  @ParameterizedTest
  @EnumSource(Path.class)
  void rejectionByAnOpenBreakerDoesNotKeepTheLastSlot(Path path) {
    when(breaker.tryAcquirePermission()).thenReturn(false, true);

    assertThatThrownBy(() -> run(path, () -> "must-not-dispatch"))
        .isInstanceOf(ProviderUnavailableException.class);

    assertThat(dispatched).hasValue(0);
    assertThat(usage.recent(10)).singleElement().satisfies(record -> {
      assertThat(record.outcome()).isEqualTo(GatewayUsageLog.Outcome.BREAKER_OPEN);
      assertThat(record.attempts()).isZero();
    });
    assertThat(budget.snapshot(TUTOR).calls()).isZero();

    assertThat(run(path, () -> "recovered")).isEqualTo("recovered");
    assertThat(dispatched).hasValue(1);
    assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(1);
  }

  @ParameterizedTest
  @EnumSource(Path.class)
  void unchargedProviderFailureAllowsTheNextRequestToUseTheLastSlot(Path path) {
    assertThatThrownBy(() -> run(path, () -> {
      throw new ProviderException("PROVIDER_CONNECTION_FAILED", "fixture transport failure", null,
          ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
    })).isInstanceOf(RuntimeException.class);

    assertThat(dispatched).hasValue(1);
    assertThat(budget.snapshot(TUTOR).calls()).isZero();
    assertThat(run(path, () -> "recovered")).isEqualTo("recovered");
    assertThat(dispatched).hasValue(2);
    assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(1);
  }

  @ParameterizedTest
  @EnumSource(Path.class)
  void aSuccessfulCallConsumesTheLastSlotAndRejectsTheNextDispatch(Path path) {
    assertThat(run(path, () -> "accepted")).isEqualTo("accepted");

    assertThatThrownBy(() -> run(path, () -> "not dispatched"))
        .isInstanceOf(BudgetExceededException.class);

    assertThat(dispatched).hasValue(1);
    assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(1);
    assertThat(usage.recent(10)).anySatisfy(record -> {
      assertThat(record.outcome()).isEqualTo(GatewayUsageLog.Outcome.BUDGET_EXCEEDED);
      assertThat(record.attempts()).isZero();
    });
  }

  @ParameterizedTest
  @EnumSource(Path.class)
  void aPolicyLookupFailureCannotBeReportedAsConsumedBudget(Path path) {
    var dependencyFailure = new IllegalStateException("fixture policy storage unavailable");
    when(policies.currentLimits(TUTOR)).thenThrow(dependencyFailure);

    assertThatThrownBy(() -> run(path, () -> "not dispatched")).isSameAs(dependencyFailure);

    assertThat(dispatched).hasValue(0);
    assertThat(usage.recent(10)).noneSatisfy(record ->
        assertThat(record.outcome()).isEqualTo(GatewayUsageLog.Outcome.BUDGET_EXCEEDED));
    doReturn(Optional.of(limit(1, 1000))).when(policies).currentLimits(TUTOR);
    assertThat(run(path, () -> "recovered")).isEqualTo("recovered");
  }

  @ParameterizedTest
  @EnumSource(Path.class)
  void providerTokensFromSuccessAreUsedForTheNextAdmission(Path path) {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limit(10, 12)));

    assertThat(run(path, () -> "one response with twelve tokens")).isNotBlank();
    assertThatThrownBy(() -> run(path, () -> "not dispatched"))
        .isInstanceOf(BudgetExceededException.class);

    assertThat(dispatched).hasValue(1);
    assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(1);
  }

  @Test
  void aLegacyCallAndATutorCallShareTheLastSlotWithoutDoubleDispatch() throws Exception {
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    try (var workers = Executors.newSingleThreadExecutor()) {
      var running = workers.submit(() -> run(Path.LEGACY, () -> {
        entered.countDown();
        await(release);
        return "completed";
      }));
      try {
        assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> run(Path.TUTOR, () -> "not dispatched"))
            .isInstanceOf(BudgetExceededException.class);
        assertThat(dispatched).hasValue(1);
      } finally {
        release.countDown();
      }
      assertThat(running.get(3, TimeUnit.SECONDS)).isEqualTo("completed");
    }
    assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(1);
  }

  @Test
  void aRejectedTutorObserverDoesNotLeakThePermitWhenItThrows() {
    when(breaker.tryAcquirePermission()).thenReturn(false, true);
    var observerFailure = new IllegalStateException("fixture observer stopped");

    assertThatThrownBy(() -> executor.runTutor(spec(() -> "not dispatched"), observation -> {
      throw observerFailure;
    })).isSameAs(observerFailure);

    assertThat(dispatched).hasValue(0);
    assertThat(run(Path.TUTOR, () -> "recovered")).isEqualTo("recovered");
  }

  @Test
  void anInterruptedCallerDoesNotReserveASlotBeforeTheNextRequest() {
    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> run(Path.TUTOR, () -> "not dispatched")).isInstanceOf(RuntimeException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
      assertThat(dispatched).hasValue(0);
    } finally {
      Thread.interrupted();
    }

    assertThat(run(Path.TUTOR, () -> "recovered")).isEqualTo("recovered");
  }

  @Test
  void aPersonalCallCanProceedAtThePlatformLimitWithoutChangingIt() {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limit(0, 0)));

    assertThat(PersonalKeyCall.with(() -> run(Path.TUTOR, () -> "personal"))).isEqualTo("personal");
    assertThat(budget.snapshot(TUTOR).calls()).isZero();
    assertThatThrownBy(() -> run(Path.TUTOR, () -> "not dispatched"))
        .isInstanceOf(BudgetExceededException.class);
    assertThat(dispatched).hasValue(1);
  }

  @Test
  void aBudgetRejectionObservationHasNoProviderAttempt() {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(limit(0, 1000)));
    var observed = new ArrayList<GatewayExecutor.FailureObservation>();

    assertThatThrownBy(() -> executor.runTutor(spec(() -> "not dispatched"), observed::add))
        .isInstanceOf(BudgetExceededException.class);

    assertThat(observed).singleElement().satisfies(observation -> {
      assertThat(observation.attempts()).isZero();
      assertThat(observation.facts().signal()).isEqualTo(InvocationFailurePolicy.Signal.BUDGET_EXHAUSTED);
    });
    assertThat(dispatched).hasValue(0);
  }

  private String run(Path path, Supplier<String> provider) {
    return path == Path.LEGACY
        ? executor.run(spec(provider))
        : executor.runTutor(spec(provider), ignored -> { });
  }

  private GatewayExecutor.Spec<String> spec(Supplier<String> provider) {
    return new GatewayExecutor.Spec<>(new GatewayExecutor.Target(TUTOR, PROVIDER, "fixture-model"),
        new GatewayExecutor.Execution<>(7, Duration.ofSeconds(8), new GatewayExecutor.Callbacks<>(() -> {
          dispatched.incrementAndGet();
          return provider.get();
        }, response -> new int[] {7, 5}, response -> { })),
        new GatewayExecutor.FailurePolicy("fixture timeout", "fixture failure", ModelTimeoutException::new, false));
  }

  private BudgetPolicyLimits limit(long calls, long tokens) {
    return new BudgetPolicyLimits(calls, tokens, BigDecimal.TEN);
  }

  private void await(CountDownLatch latch) {
    try {
      if (!latch.await(5, TimeUnit.SECONDS)) {
        throw new IllegalStateException("The fixture did not release the provider");
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("The fixture was interrupted", interrupted);
    }
  }

  private enum Path {
    LEGACY,
    TUTOR
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class GatewayTutorPolicyTest {
  private static final GatewayPolicy FAST = new GatewayPolicy(3, Duration.ZERO, 2, 50f, Duration.ofMinutes(1));
  private final GatewayBudget budget = new GatewayBudget();
  private final GatewayUsageLog usage = new GatewayUsageLog();
  private final CircuitBreaker breaker = mock(CircuitBreaker.class);
  private final ArrayList<GatewayExecutor.FailureObservation> observations = new ArrayList<>();

  @ParameterizedTest
  @EnumSource(ProviderFailureCategory.class)
  void usesAllCategoriesAndCompletesExactlyOnePermissionWithoutRetry(ProviderFailureCategory category) {
    var executor = executor();
    var calls = new AtomicInteger();
    var original = new ProviderException("PROVIDER_INVOCATION_FAILED", "safe",
        new RuntimeException("synthetic-body-prompt-key-private"), ProviderFailure.of(category));
    assertThatThrownBy(() -> executor.runTutor(spec(ModelFunction.TUTOR, () -> {
      calls.incrementAndGet();
      throw original;
    }, ignored -> { }), observations::add)).isInstanceOf(IllegalStateException.class)
        .hasMessage("controlled failure").hasRootCauseMessage("synthetic-body-prompt-key-private");
    assertThat(calls).hasValue(1);
    assertThat(observations).hasSize(1);
    var result = observations.getFirst();
    assertThat(result.facts().failure().category()).isEqualTo(category);
    assertThat(result.attempts()).isEqualTo(1);
    assertThat(result.toString()).doesNotContain("synthetic-body-prompt-key-private", "safe");
    assertThat(result.decision().action()).isEqualTo(
        category == ProviderFailureCategory.INVALID_REQUEST || category == ProviderFailureCategory.UNKNOWN
            ? Action.STOP : Action.NEXT_CANDIDATE);
    boolean unavailable = category == ProviderFailureCategory.TIMEOUT
        || category == ProviderFailureCategory.TRANSPORT_FAILURE || category == ProviderFailureCategory.PROVIDER_FAILURE;
    verify(breaker, times(unavailable ? 1 : 0)).onError(anyLong(), eq(TimeUnit.MILLISECONDS), any());
    verify(breaker, times(unavailable ? 0 : 1)).releasePermission();
    verify(breaker, never()).onSuccess(anyLong(), any());
    assertThat(usage.recent(1).getFirst().attempts()).isEqualTo(1);
  }

  @Test
  void successFinishesOnceAndPreservesUsageAndBudget() {
    assertThat(executor().runTutor(spec(ModelFunction.TUTOR, () -> "ok", ignored -> { }), observations::add)).isEqualTo("ok");
    verify(breaker).onSuccess(anyLong(), eq(TimeUnit.MILLISECONDS));
    verify(breaker, never()).releasePermission();
    verify(breaker, never()).onError(anyLong(), any(), any());
    assertThat(observations).isEmpty();
    assertThat(budget.snapshot(ModelFunction.TUTOR).calls()).isEqualTo(1);
    assertThat(usage.recent(1).getFirst().outcome()).isEqualTo(GatewayUsageLog.Outcome.OK);
  }

  @Test
  void schemaFailureStopsButCountsAResponseExactlyOnce() {
    var original = new InvalidModelResponseException("controlled schema failure");
    assertThatThrownBy(() -> executor().runTutor(spec(ModelFunction.TUTOR, () -> "invalid", ignored -> {
      throw original;
    }), observations::add)).isSameAs(original);
    assertThat(observations.getFirst().facts().signal()).isEqualTo(Signal.INVALID_RESPONSE);
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.STOP);
    verify(breaker).onSuccess(anyLong(), eq(TimeUnit.MILLISECONDS));
    verify(breaker, never()).releasePermission();
    verify(breaker, never()).onError(anyLong(), any(), any());
    assertThat(usage.recent(5)).hasSize(1);
    assertThat(usage.recent(1).getFirst().outcome()).isEqualTo(GatewayUsageLog.Outcome.INVALID_RESPONSE);
  }

  @Test
  void budgetStopsBeforeAcquiringPermissionOrCallingTheAdapter() {
    var executor = executor();
    budget.setLimit(ModelFunction.TUTOR, new GatewayBudget.Limit(1, BigDecimal.valueOf(100)));
    budget.record(ModelFunction.TUTOR, BigDecimal.ZERO);
    var calls = new AtomicInteger();
    assertThatThrownBy(() -> executor.runTutor(spec(ModelFunction.TUTOR, () -> {
      calls.incrementAndGet();
      return "ok";
    }, ignored -> { }), observations::add)).isInstanceOf(BudgetExceededException.class);
    assertThat(calls).hasValue(0);
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.STOP);
    assertThat(observations.getFirst().attempts()).isZero();
    verify(breaker, never()).tryAcquirePermission();
    verify(breaker, never()).releasePermission();
  }

  @Test
  void deniedBreakerProducesNextWithoutConsumingAnAttemptOrReleasingAPermission() {
    var executor = executor();
    when(breaker.tryAcquirePermission()).thenReturn(false);
    var calls = new AtomicInteger();
    assertThatThrownBy(() -> executor.runTutor(spec(ModelFunction.TUTOR, () -> {
      calls.incrementAndGet();
      return "ok";
    }, ignored -> { }), observations::add)).isInstanceOf(ProviderUnavailableException.class);
    assertThat(calls).hasValue(0);
    assertThat(observations.getFirst().facts().signal()).isEqualTo(Signal.BREAKER_REJECTED);
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.NEXT_CANDIDATE);
    assertThat(observations.getFirst().attempts()).isZero();
    verify(breaker, never()).releasePermission();
    verify(breaker, never()).onError(anyLong(), any(), any());
  }

  @Test
  void tutorNonTransientFailureReleasesHalfOpenPermissionAndKeepsItsPublicException() {
    var original = new ProviderException("PROVIDER_AUTHENTICATION_FAILED", "safe");
    assertThatThrownBy(() -> executor().runTutor(spec(ModelFunction.TUTOR, () -> {
      throw original;
    }, ignored -> { }), observations::add)).isSameAs(original);
    verify(breaker).releasePermission();
    assertThat(observations.getFirst().facts().failure()).isEqualTo(ProviderFailure.UNKNOWN);
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.STOP);
  }

  @Test
  void realHalfOpenBreakerDoesNotLeakPermitsForIgnoredFailures() {
    var breakers = new ProviderBreakers(FAST);
    var actual = breakers.of("fake");
    actual.transitionToOpenState();
    actual.transitionToHalfOpenState();
    var executor = new GatewayExecutor(FAST, budget, usage, breakers);
    var calls = new AtomicInteger();
    for (int i = 0; i < 12; i++) {
      assertThatThrownBy(() -> executor.runTutor(spec(ModelFunction.TUTOR, () -> {
        calls.incrementAndGet();
        throw new ProviderException("PROVIDER_AUTHENTICATION_FAILED", "safe");
      }, ignored -> { }), observations::add)).isInstanceOf(ProviderException.class);
    }
    assertThat(calls).hasValue(12);
    assertThat(actual.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
  }

  @Test
  void legacyNonTransientFailureReleasesHalfOpenPermissionForTheNextRealCall() {
    var breakers = new ProviderBreakers(FAST);
    var actual = breakers.of("fake");
    actual.transitionToOpenState();
    actual.transitionToHalfOpenState();
    var executor = new GatewayExecutor(FAST, new GatewayBudget(), new GatewayUsageLog(), breakers);
    var calls = new AtomicInteger();

    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> executor.run(spec(ModelFunction.EVALUATOR, () -> {
        calls.incrementAndGet();
        throw new ProviderException("PROVIDER_AUTHENTICATION_FAILED", "safe");
      }, ignored -> { }))).isInstanceOf(ProviderException.class);
    }

    assertThat(calls).hasValue(2);
    assertThat(actual.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
  }

  @Test
  void timeoutProducesNextAndCompletesAvailabilityOnce() {
    var executor = executor();
    var normal = spec(ModelFunction.TUTOR, blocking(), ignored -> { });
    var shortAttempt = new GatewayExecutor.Spec<>(normal.target(),
        new GatewayExecutor.Execution<>(1, Duration.ofMillis(50), normal.execution().callbacks()), normal.failure());
    assertThatThrownBy(() -> executor.runTutor(shortAttempt, observations::add))
        .isInstanceOf(ModelTimeoutException.class).hasMessage("controlled timeout");
    assertThat(observations.getFirst().facts().signal()).isEqualTo(Signal.ATTEMPT_TIMEOUT);
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.NEXT_CANDIDATE);
    verify(breaker).onError(anyLong(), eq(TimeUnit.MILLISECONDS), any());
    verify(breaker, never()).releasePermission();
  }

  @Test
  void alreadyInterruptedCallerStopsBeforeAcquiringPermissionOrStartingAnAttempt() {
    var executor = executor();
    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> executor.runTutor(spec(ModelFunction.TUTOR, blocking(), ignored -> { }), observations::add))
          .isInstanceOf(ModelUnavailableException.class).hasMessageContaining("interrumpida");
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
      assertThat(observations.getFirst().facts().signal()).isEqualTo(Signal.CANCELLED);
      assertThat(observations.getFirst().decision().action()).isEqualTo(Action.STOP);
      assertThat(observations.getFirst().attempts()).isZero();
      verify(breaker, never()).tryAcquirePermission();
      verify(breaker, never()).releasePermission();
      verify(breaker, never()).onError(anyLong(), any(), any());
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void interruptionDuringAnAttemptReleasesItsPermissionExactlyOnce() throws Exception {
    var executor = executor();
    var entered = new CountDownLatch(1);
    var block = blocking();
    var error = new java.util.concurrent.atomic.AtomicReference<Throwable>();
    var caller = Thread.ofPlatform().start(() -> {
      try {
        executor.runTutor(spec(ModelFunction.TUTOR, () -> {
          entered.countDown();
          return block.get();
        }, ignored -> { }), observations::add);
      } catch (RuntimeException failure) {
        error.set(failure);
      }
    });
    try {
      assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
      caller.interrupt();
      caller.join(2000);
      assertThat(caller.isAlive()).isFalse();
      assertThat(error.get()).isInstanceOf(IllegalStateException.class);
      assertThat(observations.getFirst().facts().signal()).isEqualTo(Signal.CANCELLED);
      verify(breaker).releasePermission();
      verify(breaker, never()).onError(anyLong(), any(), any());
    } finally {
      caller.interrupt();
      caller.join(2000);
    }
  }

  @Test
  void legacyInterruptionDuringAnAttemptReleasesItsPermission() throws Exception {
    var executor = executor();
    var entered = new CountDownLatch(1);
    var block = blocking();
    var error = new java.util.concurrent.atomic.AtomicReference<Throwable>();
    var caller = Thread.ofPlatform().start(() -> {
      try {
        executor.run(spec(ModelFunction.EVALUATOR, () -> {
          entered.countDown();
          return block.get();
        }, ignored -> { }));
      } catch (RuntimeException failure) {
        error.set(failure);
      }
    });
    try {
      assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
      caller.interrupt();
      caller.join(2000);
      assertThat(caller.isAlive()).isFalse();
      assertThat(error.get()).isInstanceOf(IllegalStateException.class);
      verify(breaker).releasePermission();
      verify(breaker, never()).onError(anyLong(), any(), any());
    } finally {
      caller.interrupt();
      caller.join(2000);
    }
  }

  @ParameterizedTest
  @EnumSource(ModelFunction.class)
  void legacyEntryRetainsRetriesEvenForSpecsWhoseFunctionIsTutor(ModelFunction function) {
    var calls = new AtomicInteger();
    assertThatThrownBy(() -> executor().run(spec(function, () -> {
      calls.incrementAndGet();
      throw new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null, ProviderFailure.http(400));
    }, ignored -> { }))).isInstanceOf(IllegalStateException.class);
    assertThat(calls).hasValue(3);
    verify(breaker).onError(anyLong(), eq(TimeUnit.MILLISECONDS), any());
    verify(breaker, never()).releasePermission();
  }

  @Test
  void theCodeAgentRunsTheTutorProfileWithItsOwnBudget() {
    assertThat(executor().runTutor(spec(ModelFunction.CODE_AGENT, () -> "ok", ignored -> { }), observations::add))
        .isEqualTo("ok");

    assertThat(budget.snapshot(ModelFunction.CODE_AGENT).calls()).isEqualTo(1);
    assertThat(budget.snapshot(ModelFunction.TUTOR).calls()).isZero();
  }

  @Test
  void rejectsWrongProfileAndMissingObserverBeforeAcquiringPermission() {
    var executor = executor();
    assertThatThrownBy(() -> executor.runTutor(spec(ModelFunction.EVALUATOR, () -> "ok", ignored -> { }), observations::add))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> executor.runTutor(spec(ModelFunction.TUTOR, () -> "ok", ignored -> { }), null))
        .isInstanceOf(NullPointerException.class);
    verify(breaker, never()).tryAcquirePermission();
  }

  private GatewayExecutor executor() {
    var breakers = mock(ProviderBreakers.class);
    when(breakers.of("fake")).thenReturn(breaker);
    // Toda función con breaker propio (p. ej. PRACTICAL_GRADER, AGENT, MODERATOR, CALIBRATION_COPILOT)
    // usa la misma política con otra clave.
    for (ModelFunction function : ModelFunction.values()) {
      if (function.ownBreaker()) {
        when(breakers.of("fake|" + function.name().toLowerCase(java.util.Locale.ROOT))).thenReturn(breaker);
      }
    }
    when(breaker.tryAcquirePermission()).thenReturn(true);
    return new GatewayExecutor(FAST, budget, usage, breakers);
  }

  private static GatewayExecutor.Spec<String> spec(ModelFunction function, Supplier<String> call, Consumer<String> validator) {
    return new GatewayExecutor.Spec<>(new GatewayExecutor.Target(function, "fake", "m"),
        new GatewayExecutor.Execution<>(1, Duration.ofSeconds(1), new GatewayExecutor.Callbacks<>(call, ignored -> new int[] {1, 1}, validator)),
        new GatewayExecutor.FailurePolicy("controlled timeout", "controlled failure", ModelTimeoutException::new, true));
  }

  private static Supplier<String> blocking() {
    var latch = new CountDownLatch(1);
    return () -> {
      try {
        latch.await();
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
      return "late";
    };
  }
}

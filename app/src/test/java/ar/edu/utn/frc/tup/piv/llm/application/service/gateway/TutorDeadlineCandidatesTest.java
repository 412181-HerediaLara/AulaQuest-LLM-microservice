package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Availability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.NextConstraint;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Candidatos simulados; el selector productivo pertenece a #4932. */
class TutorDeadlineCandidatesTest {
  private static final Duration TOTAL = Duration.ofMillis(2500);
  private static final GatewayPolicy NO_BREAKER = new GatewayPolicy(
      3, Duration.ofMillis(200), Integer.MAX_VALUE, 100f, Duration.ofSeconds(1));
  private final AtomicLong ticker = new AtomicLong();
  private final GatewayBudget budget = new GatewayBudget();
  private final GatewayUsageLog usage = new GatewayUsageLog();
  private final List<GatewayExecutor.FailureObservation> observations = new ArrayList<>();

  @Test
  void fastFailureAllowsNextCandidateWithOnlyRemainingTime() {
    var operation = operation();
    var executor = executor(NO_BREAKER);
    var timeouts = new ArrayList<Duration>();
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor.runTutor(spec("A", timeout -> {
      timeouts.add(timeout);
      advance(600);
      throw unavailable();
    }), operation, observations::add)).isInstanceOf(IllegalStateException.class);
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.NEXT_CANDIDATE);
    assertThat(operation.examineCandidate()).isTrue();
    assertThat(executor.runTutor(spec("B", timeout -> {
      timeouts.add(timeout);
      return "ok";
    }), operation, observations::add)).isEqualTo("ok");
    assertThat(timeouts).containsExactly(TOTAL, Duration.ofMillis(1900));
    assertThat(operation.attempts()).isEqualTo(2);
    assertThat(operation.candidates()).isEqualTo(2);
  }

  @Test
  void slowFirstCandidateLeavesTheReserveSoTheNextOneStillAnswers() {
    var operation = new TutorOperation(TOTAL, 3, 3, Duration.ofMillis(800), ticker::get);
    var executor = executor(NO_BREAKER);
    var timeouts = new ArrayList<Duration>();
    operation.followedByAnother(true);
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor.runTutor(spec("A", timeout -> {
      timeouts.add(timeout);
      advance(timeout.toMillis());
      throw new ProviderException("PROVIDER_TIMEOUT", "safe", null,
          ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    }), operation, observations::add)).isInstanceOf(ModelUnavailableException.class);
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.NEXT_CANDIDATE);
    operation.followedByAnother(false);
    assertThat(operation.examineCandidate()).isTrue();
    assertThat(executor.runTutor(spec("B", timeout -> {
      timeouts.add(timeout);
      return "ok";
    }), operation, observations::add)).isEqualTo("ok");
    assertThat(timeouts).containsExactly(Duration.ofMillis(1700), Duration.ofMillis(800));
  }

  @Test
  void aTimeoutCausedByTheReserveDoesNotCountAgainstTheBreaker() {
    var breakers = mock(ProviderBreakers.class);
    var breaker = mock(CircuitBreaker.class);
    when(breakers.of("a")).thenReturn(breaker);
    when(breaker.tryAcquirePermission()).thenReturn(true);
    var executor = new GatewayExecutor(
        new GatewayPolicy(3, Duration.ofMillis(200), 2, 50f, Duration.ofSeconds(1)), budget, usage, breakers);
    var reserved = new TutorOperation(TOTAL, 3, 3, Duration.ofMillis(800), ticker::get);
    reserved.followedByAnother(true);
    assertThat(reserved.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor.runTutor(spec("A", timeout -> {
      advance(timeout.toMillis());
      throw new ProviderException("PROVIDER_TIMEOUT", "safe", null,
          ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    }), reserved, observations::add)).isInstanceOf(ModelUnavailableException.class);
    assertThat(reserved.attemptCutByReserve()).isTrue();
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.NEXT_CANDIDATE);
    assertThat(observations.getFirst().decision().availability()).isEqualTo(Availability.IGNORE);
    verify(breaker, never()).onError(anyLong(), eq(TimeUnit.MILLISECONDS), any());

    var alone = new TutorOperation(TOTAL, 3, 3, Duration.ofMillis(800), ticker::get);
    assertThat(alone.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor.runTutor(spec("A", timeout -> {
      advance(timeout.toMillis() / 2);
      throw new ProviderException("PROVIDER_TIMEOUT", "safe", null,
          ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    }), alone, observations::add)).isInstanceOf(ModelUnavailableException.class);
    assertThat(alone.attemptCutByReserve()).isFalse();
    verify(breaker).onError(anyLong(), eq(TimeUnit.MILLISECONDS), any());
  }

  @Test
  void firstCandidateMayConsumeTheGlobalDeadlineAndStopsBeforeCandidateB() {
    var operation = operation();
    var breakers = mock(ProviderBreakers.class);
    var breaker = mock(CircuitBreaker.class);
    when(breakers.of("a")).thenReturn(breaker);
    when(breaker.tryAcquirePermission()).thenReturn(true);
    var policy = new GatewayPolicy(3, Duration.ofMillis(200), 2, 50f, Duration.ofSeconds(1));
    var executor = new GatewayExecutor(policy, budget, usage, breakers);
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor.runTutor(spec("A", ignored -> {
      advance(2500);
      return "late";
    }), operation, observations::add)).isInstanceOf(ModelTimeoutException.class);
    assertThat(observations.getFirst().facts().signal()).isEqualTo(Signal.DEADLINE_EXHAUSTED);
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.STOP);
    assertThat(observations.getFirst().decision().availability()).isEqualTo(Availability.RESPONDED);
    assertThat(operation.examineCandidate()).isFalse();
    assertThat(operation.attempts()).isEqualTo(1);
    var record = usage.recent(1).getFirst();
    assertThat(record.outcome()).isEqualTo(GatewayUsageLog.Outcome.TIMEOUT);
    assertThat(record.inputTokens()).isEqualTo(1);
    assertThat(record.outputTokens()).isEqualTo(1);
    assertThat(budget.snapshot(ModelFunction.TUTOR).calls()).isEqualTo(1);
    verify(breaker).onSuccess(anyLong(), eq(TimeUnit.MILLISECONDS));
    verify(breaker, never()).onError(anyLong(), eq(TimeUnit.MILLISECONDS), any());
  }

  @Test
  void adapterFailureAfterDeadlineIsReportedAsTimeout() {
    var operation = operation();
    var executor = executor(NO_BREAKER);
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor.runTutor(spec("A", ignored -> {
      advance(2500);
      throw new InvocationDeadlineExceededException();
    }), operation, observations::add)).isInstanceOf(ModelTimeoutException.class);
    assertThat(observations.getFirst().facts().signal()).isEqualTo(Signal.DEADLINE_EXHAUSTED);
    assertThat(observations.getFirst().decision().availability()).isEqualTo(Availability.FAILURE);
    assertThat(usage.recent(1).getFirst().outcome()).isEqualTo(GatewayUsageLog.Outcome.TIMEOUT);
  }

  @Test
  void providerTimeoutAfterDeadlineIsReportedAsTimeout() {
    var operation = operation();
    var executor = executor(NO_BREAKER);
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor.runTutor(spec("A", ignored -> {
      advance(2500);
      throw new ProviderException("PROVIDER_TIMEOUT", "safe", null,
          ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    }), operation, observations::add)).isInstanceOf(ModelTimeoutException.class);
    assertThat(observations.getFirst().facts().signal()).isEqualTo(Signal.DEADLINE_EXHAUSTED);
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.STOP);
    assertThat(usage.recent(1).getFirst().outcome()).isEqualTo(GatewayUsageLog.Outcome.TIMEOUT);
  }

  @Test
  void accessDeniedAtDeadlineRetainsProviderFailure() {
    var operation = operation();
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor(NO_BREAKER).runTutor(spec("A", ignored -> {
      advance(2500);
      throw new ProviderException("PROVIDER_AUTHENTICATION_FAILED", "safe", null,
          ProviderFailure.http(401));
    }), operation, observations::add)).isInstanceOf(ProviderException.class);
    assertThat(observations.getFirst().facts().signal()).isEqualTo(Signal.PROVIDER);
    assertThat(observations.getFirst().facts().failure()).isEqualTo(ProviderFailure.http(401));
    assertThat(usage.recent(1).getFirst().outcome()).isEqualTo(GatewayUsageLog.Outcome.PROVIDER_ERROR);
  }

  @Test
  void contextualTutorRequiresTimedCallback() {
    var operation = operation();
    var valid = spec("A", ignored -> "ok");
    var missing = new GatewayExecutor.Spec<>(valid.target(),
        new GatewayExecutor.Execution<>(valid.inputTokens(), valid.timeout(),
            valid.execution().callbacks()), valid.failure());
    assertThatThrownBy(() -> executor(NO_BREAKER).runTutor(missing, operation, observations::add))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("timedCall");
    assertThat(operation.attempts()).isZero();
  }

  @Test
  void threeCandidatesShareClockAndFourthIsNotExamined() {
    var operation = operation();
    var executor = executor(NO_BREAKER);
    var timeouts = new ArrayList<Duration>();
    for (int i = 0; i < 3; i++) {
      String candidate = "ABC".substring(i, i + 1);
      assertThat(operation.examineCandidate()).isTrue();
      assertThatThrownBy(() -> executor.runTutor(spec(candidate, timeout -> {
        timeouts.add(timeout);
        advance(400);
        throw unavailable();
      }), operation, observations::add)).isInstanceOf(IllegalStateException.class);
    }
    assertThat(timeouts).containsExactly(TOTAL, Duration.ofMillis(2100), Duration.ofMillis(1700));
    assertThat(operation.examineCandidate()).isFalse();
    assertThat(operation.attempts()).isEqualTo(3);
    assertThat(operation.remaining()).isEqualTo(Duration.ofMillis(1300));
  }

  @Test
  void ineligibleCandidateAndOpenBreakerDoNotSpendInferenceAttempt() {
    var operation = operation();
    var breakers = mock(ProviderBreakers.class);
    var breaker = mock(CircuitBreaker.class);
    when(breakers.of("a")).thenReturn(breaker);
    when(breakers.of("b")).thenReturn(breaker);
    when(breaker.tryAcquirePermission()).thenReturn(false, true);
    var policy = new GatewayPolicy(3, Duration.ofMillis(200), 2, 50f, Duration.ofSeconds(1));
    var executor = new GatewayExecutor(policy, budget, usage, breakers);
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor.runTutor(spec("A", ignored -> "not called"),
        operation, observations::add)).isInstanceOf(ProviderUnavailableException.class);
    assertThat(operation.attempts()).isZero();
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.NEXT_CANDIDATE);
    // El selector futuro puede descartar un candidato antes de entregarlo al Gateway.
    assertThat(operation.examineCandidate()).isTrue();
    assertThat(operation.attempts()).isZero();
    assertThat(operation.examineCandidate()).isTrue();
    assertThat(executor.runTutor(spec("B", ignored -> "ok"), operation, observations::add)).isEqualTo("ok");
    assertThat(operation.attempts()).isEqualTo(1);
    verify(breaker, never()).releasePermission();
    verify(breaker).onSuccess(anyLong(), eq(TimeUnit.MILLISECONDS));
  }

  @Test
  void budgetStopsBeforeSdkAndDoesNotSpendAttempt() {
    var operation = operation();
    budget.setLimit(ModelFunction.TUTOR, new GatewayBudget.Limit(1, BigDecimal.valueOf(100)));
    budget.record(ModelFunction.TUTOR, BigDecimal.ZERO);
    var calls = new AtomicInteger();
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> executor(NO_BREAKER).runTutor(spec("A", ignored -> {
      calls.incrementAndGet();
      return "ok";
    }), operation, observations::add)).isInstanceOf(BudgetExceededException.class);
    assertThat(calls).hasValue(0);
    assertThat(operation.attempts()).isZero();
    assertThat(observations.getFirst().decision().action()).isEqualTo(Action.STOP);
  }

  @Test
  void retryAndBackoffUseTheSameDeadlineAndAttemptCap() {
    var operation = operation();
    var executor = executor(NO_BREAKER);
    var sleeps = new ArrayList<Long>();
    var timeouts = new ArrayList<Duration>();
    var retry = retryExecution(executor, millis -> {
      sleeps.add(millis);
      advance(millis);
    });
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> retry.run(spec("A", timeout -> {
      timeouts.add(timeout);
      throw unavailable();
    }), observations::add, operation)).isInstanceOf(IllegalStateException.class);
    assertThat(timeouts).containsExactly(TOTAL, Duration.ofMillis(2300), Duration.ofMillis(2100));
    assertThat(sleeps).containsExactly(200L, 200L);
    assertThat(operation.attempts()).isEqualTo(3);
    assertThat(operation.canAttempt()).isFalse();
  }

  @Test
  void retrySkipsBackoffWhenItWouldLeaveNoTime() {
    var operation = operation();
    var executor = executor(NO_BREAKER);
    var sleeps = new AtomicInteger();
    var retry = retryExecution(executor, ignored -> sleeps.incrementAndGet());
    assertThat(operation.examineCandidate()).isTrue();
    assertThatThrownBy(() -> retry.run(spec("A", ignored -> {
      advance(2400);
      throw unavailable();
    }), observations::add, operation)).isInstanceOf(IllegalStateException.class);
    assertThat(operation.attempts()).isEqualTo(1);
    assertThat(sleeps).hasValue(0);
  }

  @Test
  void interruptionDuringBackoffEmitsStopAndPreservesFlag() {
    var operation = operation();
    var retry = retryExecution(executor(NO_BREAKER), ignored -> {
      throw new InterruptedException();
    });
    assertThat(operation.examineCandidate()).isTrue();
    try {
      assertThatThrownBy(() -> retry.run(spec("A", ignored -> {
        throw unavailable();
      }), observations::add, operation)).isInstanceOf(ModelUnavailableException.class)
          .hasMessageContaining("interrumpida");
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
      assertThat(observations.getLast().facts().signal()).isEqualTo(Signal.CANCELLED);
      assertThat(observations.getLast().decision().action()).isEqualTo(Action.STOP);
      assertThat(operation.attempts()).isEqualTo(1);
    } finally {
      Thread.interrupted();
    }
  }

  private TutorOperation operation() {
    return new TutorOperation(TOTAL, 3, 3, ticker::get);
  }

  private void advance(long millis) {
    ticker.addAndGet(Duration.ofMillis(millis).toNanos());
  }

  private GatewayExecutor executor(GatewayPolicy policy) {
    return new GatewayExecutor(policy, budget, usage, new ProviderBreakers(policy));
  }

  private TutorGatewayExecution retryExecution(GatewayExecutor executor, TutorGatewayExecution.Sleeper sleeper) {
    return new TutorGatewayExecution(executor, NO_BREAKER, new ProviderBreakers(NO_BREAKER), facts -> {
      if (facts.signal() == Signal.PROVIDER) {
        return new Decision(Action.RETRY_SAME, NextConstraint.ELIGIBLE, Availability.FAILURE);
      }
      return new InvocationFailurePolicy().decide(ModelFunction.TUTOR, facts.signal(), facts.failure());
    }, sleeper);
  }

  private GatewayExecutor.Spec<String> spec(String candidate, Function<Duration, String> call) {
    var callbacks = new GatewayExecutor.Callbacks<String>(() -> {
      throw new AssertionError("legacy callback");
    }, ignored -> new int[] {1, 1}, ignored -> { });
    return new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.TUTOR,
        candidate.toLowerCase(java.util.Locale.ROOT), "synthetic-model"),
        new GatewayExecutor.Execution<>(1, TOTAL, callbacks, call),
        new GatewayExecutor.FailurePolicy("controlled timeout", "controlled failure",
            ModelTimeoutException::new, false));
  }

  private ProviderException unavailable() {
    return new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null,
        ProviderFailure.http(503));
  }
}

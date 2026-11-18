package ar.edu.utn.frc.tup.piv.llm.application.inference;

import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.KEY;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.PAYLOAD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCost;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Detail;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStateMachine;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Un error transitorio del proveedor espera hasta que vence la ventana; una
 * falla del pedido no espera nunca. */
class ProviderRetryWindowTest {
  private static final Instant ACCEPTED = Instant.parse("2026-11-03T13:40:00Z");
  private final InferenceTestDoubles.Operations operations = new InferenceTestDoubles.Operations();
  private final InferenceTestDoubles.Budget budget = new InferenceTestDoubles.Budget();
  private final InferenceTestDoubles.Model model = new InferenceTestDoubles.Model();
  private Instant now = ACCEPTED;
  private final Clock clock = new Clock() {
    @Override
    public java.time.ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  };
  private final ExecuteInference execute = new ExecuteInference(
      new InferencePorts(operations, id -> CourseAiMode.AI_ENABLED, budget, model), new ObjectMapper(),
      new ProviderRetryWindow(Duration.ofMinutes(25), clock));

  private InferenceOperation start() {
    operations.createdAt = ACCEPTED;
    operations.insert(InferenceOperation.accepted(KEY, "h", PAYLOAD));
    budget.reserve(KEY, PAYLOAD.estimatedUsd());
    return operations.find(KEY).orElseThrow();
  }

  private InferenceOperation run(Instant at) {
    now = at;
    return execute.execute(KEY).orElseThrow();
  }

  private void providerFails(String summary) {
    model.next = () -> {
      throw new InferenceProviderUnavailableException(WaitReason.MODEL_UNAVAILABLE, summary,
          new IllegalStateException("502"));
    };
  }

  @Test
  void aTransientErrorWaitsInsideTheWindowAndRecoversWithTheSameId() {
    start();
    providerFails("HTTP 502 (PROVIDER_FAILURE)");

    var waiting = run(ACCEPTED.plusSeconds(1));
    var stillWaiting = run(ACCEPTED.plus(Duration.ofMinutes(24)));
    model.next = () -> InferenceTestDoubles.Model.reply("{\"score\":80}");
    var done = run(ACCEPTED.plus(Duration.ofMinutes(24)).plusSeconds(59));

    assertThat(waiting.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(waiting.detail().waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);
    assertThat(stillWaiting.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
  }

  @Test
  void withTheLeverOffTheFirstFailureIsNeverRecorded() {
    start();
    providerFails("HTTP 502 (PROVIDER_FAILURE)");

    run(ACCEPTED.plusSeconds(1));
    model.ready = false;
    run(ACCEPTED.plusSeconds(2));

    assertThat(operations.providerWaitStartedAt).isNull();
  }

  @Test
  void anExpiredRetryNeverCallsARecoveredProviderOrReservesAgain() {
    start();
    providerFails("HTTP 503 (PROVIDER_FAILURE)");
    run(ACCEPTED.plusSeconds(1));
    int calls = model.invocations;
    int reservations = java.util.Collections.frequency(budget.events, "reserve");
    model.next = () -> InferenceTestDoubles.Model.reply("{\"score\":80}");

    var failed = run(ACCEPTED.plus(Duration.ofMinutes(25)));
    run(ACCEPTED.plus(Duration.ofMinutes(31)));

    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.PROVIDER_ERROR);
    assertThat(model.invocations).isEqualTo(calls);
    assertThat(java.util.Collections.frequency(budget.events, "reserve")).isEqualTo(reservations);
    assertThat(budget.held).isEmpty();
  }

  @Test
  void anUncertainOutcomeKeepsItsReservationAndIsNeverDispatchedAgain() {
    start();
    model.next = () -> {
      throw new InferenceOutcomeUnknownException("connection lost after acceptance");
    };

    var unknown = run(ACCEPTED.plusSeconds(1));
    run(ACCEPTED.plusSeconds(2));
    run(ACCEPTED.plus(Duration.ofMinutes(31)));

    assertThat(unknown.status()).isEqualTo(InferenceStatus.OUTCOME_UNKNOWN);
    assertThat(model.invocations).isEqualTo(1);
    assertThat(budget.held).containsKey(KEY);
    assertThat(budget.events).containsExactly("reserve");
  }

  @Test
  void anExpiredWindowFailsWithProviderErrorReleasesTheReservationAndKeepsTheSummary() {
    start();
    providerFails("HTTP 502 (PROVIDER_FAILURE)");

    var failed = run(ACCEPTED.plus(Duration.ofMinutes(25)));

    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.PROVIDER_ERROR);
    assertThat(failed.detail().failureMessage())
        .isEqualTo("El proveedor no respondió en 25 min: HTTP 502 (PROVIDER_FAILURE)");
    assertThat(failed.cost()).isEqualTo(InferenceCost.NONE);
    assertThat(budget.held).isEmpty();
    assertThat(budget.events).containsExactly("reserve", "release");
  }

  @Test
  void anExpiredWindowWithoutASummaryStillFails() {
    start();
    providerFails(null);

    var failed = run(ACCEPTED.plus(Duration.ofMinutes(40)));

    assertThat(failed.detail().failureMessage()).isEqualTo("El proveedor no respondió en 25 min");
  }

  @Test
  void anOpenBreakerAlsoStopsWaitingOnceTheWindowIsOver() {
    start();
    model.ready = false;

    assertThat(run(ACCEPTED.plusSeconds(5)).status()).isEqualTo(InferenceStatus.WAITING);
    var failed = run(ACCEPTED.plus(Duration.ofMinutes(26)));

    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureMessage()).isEqualTo("El proveedor no respondió en 25 min: breaker abierto");
    assertThat(model.invocations).isZero();
    assertThat(budget.held).isEmpty();
  }

  @Test
  void waitingWithoutAModelHasNoDeadlineAndNoBudgetFailsInsteadOfWaiting() {
    start();
    budget.held.clear();
    budget.available = false;
    var late = ACCEPTED.plus(Duration.ofHours(5));

    var exhausted = run(late);
    assertThat(exhausted.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(exhausted.detail().failureReason()).isEqualTo(InferenceOperation.FailureReason.BUDGET_EXHAUSTED);
    operations.rows.clear();
    start();
    budget.available = true;
    model.available = false;
    assertThat(run(late).detail().waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);
    assertThat(run(late).status()).isEqualTo(InferenceStatus.WAITING);
    budget.available = true;
    model.available = true;
    providerFails(null);
    model.next = () -> {
      throw new InferenceProviderUnavailableException(WaitReason.BUDGET_EXHAUSTED, new IllegalStateException("cap"));
    };
    var capped = run(late);
    assertThat(capped.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(capped.detail().failureReason()).isEqualTo(InferenceOperation.FailureReason.BUDGET_EXHAUSTED);
  }

  @Test
  void aModelAssignedAfterALongWaitStillGetsItsFirstAttempt() {
    start();
    model.available = false;
    var late = ACCEPTED.plus(Duration.ofHours(5));
    assertThat(run(late).status()).isEqualTo(InferenceStatus.WAITING);
    model.available = true;

    assertThat(run(late).status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(model.invocations).isEqualTo(1);
  }

  @Test
  void anExpiredRetryLosingTheCompareAndSetDoesNotReleaseAnActiveAttemptsReservation() {
    var accepted = start();
    providerFails(null);
    run(ACCEPTED.plusSeconds(1));
    budget.reserve(KEY, PAYLOAD.estimatedUsd());
    operations.interloper = accepted.dispatched();

    assertThat(run(ACCEPTED.plus(Duration.ofMinutes(26))).status()).isEqualTo(InferenceStatus.DISPATCHED);
    assertThat(budget.held).containsKey(KEY);
    assertThat(model.invocations).isEqualTo(1);
  }

  @Test
  void aRejectionOfTheRequestFailsAtOnceWithASafeDetail() {
    start();
    model.next = () -> {
      throw new InferenceProviderRejectedException("provider call failed", "HTTP 422 (INVALID_REQUEST)", null);
    };

    var failed = run(ACCEPTED.plusSeconds(1));

    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureMessage())
        .isEqualTo("El proveedor rechazó el pedido: HTTP 422 (INVALID_REQUEST)");
    assertThat(budget.events).containsExactly("reserve", "release");
  }

  @Test
  void aRejectionWithoutASummaryKeepsTheFixedText() {
    start();
    model.next = () -> {
      throw new InferenceProviderRejectedException("no model assigned");
    };

    assertThat(run(ACCEPTED).detail().failureMessage()).isEqualTo(FailureReason.PROVIDER_ERROR.detail());
  }

  @Test
  void theWindowRequiresItsParametersAndComparesAgainstTheClock() {
    assertThatThrownBy(() -> new ProviderRetryWindow(null, clock)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ProviderRetryWindow(Duration.ZERO, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(ProviderRetryWindow.standard().window()).isEqualTo(Duration.ofMinutes(25));
    now = ACCEPTED.plus(Duration.ofMinutes(25)).minusMillis(1);
    assertThat(new ProviderRetryWindow(Duration.ofMinutes(25), clock).expired(ACCEPTED)).isFalse();
  }

  @Test
  void onlyWhatCanStillWaitForTheProviderMayFailWithoutBeingDispatched() {
    assertThat(InferenceStateMachine.allows(InferenceStatus.WAITING, InferenceStatus.FAILED)).isTrue();
    assertThat(InferenceStateMachine.allows(InferenceStatus.ACCEPTED, InferenceStatus.FAILED)).isTrue();
    assertThat(InferenceStateMachine.allows(InferenceStatus.FAILED, InferenceStatus.WAITING)).isFalse();
    assertThat(InferenceStateMachine.allows(InferenceStatus.COMPLETED, InferenceStatus.FAILED)).isFalse();
  }

  @Test
  void theStoredFailureDetailIsCappedAtTheColumnSize() {
    var detail = new Detail(null, FailureReason.PROVIDER_ERROR, null, List.of(), null, "x".repeat(600));

    assertThat(detail.failureMessage()).hasSize(500);
    assertThat(new Detail(null, null, null, List.of()).failureMessage()).isNull();
  }
}

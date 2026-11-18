package ar.edu.utn.frc.tup.piv.llm.application.inference;

import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.KEY;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.PAYLOAD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCost;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InvalidInferenceTransition;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.UnsupportedSchemaException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Núcleo de inferencia con repositorio, presupuesto y modelo falsos. */
class InferenceUseCasesTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final InferenceTestDoubles.Operations operations = new InferenceTestDoubles.Operations();
  private final InferenceTestDoubles.Budget budget = new InferenceTestDoubles.Budget();
  private final InferenceTestDoubles.Model model = new InferenceTestDoubles.Model();
  private final AtomicReference<CourseAiMode> mode = new AtomicReference<>(CourseAiMode.AI_ENABLED);
  private final AcceptInference accept = new AcceptInference(operations, id -> mode.get(), budget, mapper, model);
  private final ExecuteInference execute =
      new ExecuteInference(new InferencePorts(operations, id -> mode.get(), budget, model), mapper);
  private final ReconcileInference reconcile = new ReconcileInference(operations, model, budget, mapper);
  private final CancelInference cancel = new CancelInference(operations, budget);

  private AcceptInference.Accepted accepted(String hash) {
    return accept.accept(new AcceptInference.Command(KEY, hash, true, PAYLOAD));
  }

  private InferenceOperation run() {
    return execute.execute(KEY).orElseThrow();
  }

  @Test
  void anAcceptedRequestIsStoredWithItsReservationAndRepeatsReturnIt() {
    var first = accepted("h1");
    var again = accepted("h1");

    assertThat(first.created()).isTrue();
    assertThat(first.operation().status()).isEqualTo(InferenceStatus.ACCEPTED);
    assertThat(again.created()).isFalse();
    assertThat(again.operation()).isEqualTo(first.operation());
    assertThat(budget.events).containsExactly("reserve");
    assertThatThrownBy(() -> accepted("h2")).isInstanceOf(IdempotencyKeyReusedException.class);
  }

  @Test
  void rejectionsLeaveNoStateAndCanBeRetriedWithTheSameId() {
    var command = new AcceptInference.Command(KEY, "h", null, PAYLOAD);
    assertThatThrownBy(() -> accept.accept(command)).isInstanceOf(InferenceRejectedException.class).hasMessage("evaluator_disabled");
    assertThatThrownBy(() -> accept.accept(new AcceptInference.Command(KEY, "h", false, PAYLOAD)))
        .isInstanceOf(InferenceRejectedException.class).hasMessage("evaluator_disabled");
    mode.set(CourseAiMode.NO_AI);
    assertThatThrownBy(() -> accepted("h")).isInstanceOf(CourseAiDisabledException.class);
    mode.set(CourseAiMode.UNKNOWN);
    assertThatThrownBy(() -> accepted("h")).isInstanceOf(InferenceRejectedException.class).hasMessage("course_mode_unavailable");
    mode.set(CourseAiMode.AI_ENABLED);
    budget.available = false;
    assertThatThrownBy(() -> accepted("h")).isInstanceOf(InferenceRejectedException.class).hasMessage("budget_exhausted");
    assertThat(operations.rows).isEmpty();

    budget.available = true;
    assertThat(accepted("h").created()).isTrue();
    assertThat(new InferenceRejectedException(InferenceRejectedException.Reason.BUDGET_EXHAUSTED).reason())
        .isEqualTo(InferenceRejectedException.Reason.BUDGET_EXHAUSTED);
  }

  @Test
  void anUnsupportedOrBrokenSchemaIsRejectedBeforeReserving() {
    var unsupported = new InferenceOperation.Payload("i", "x", "{\"type\":\"number\"}", BigDecimal.ONE);
    var broken = new InferenceOperation.Payload("i", "x", "{roto", BigDecimal.ONE);

    assertThatThrownBy(() -> accept.accept(new AcceptInference.Command(KEY, "h", true, unsupported)))
        .isInstanceOf(UnsupportedSchemaException.class);
    assertThatThrownBy(() -> accept.accept(new AcceptInference.Command(KEY, "h", true, broken)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(budget.events).isEmpty();
  }

  @Test
  void aConcurrentInsertWithTheSameBodyIsARepeat() {
    var raced = new AcceptInference(new InferenceTestDoubles.Operations() {
      @Override
      public boolean insert(InferenceOperation operation) {
        rows.put(operation.key(), operation);
        return false;
      }
    }, id -> CourseAiMode.AI_ENABLED, budget, mapper, model);

    assertThat(raced.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD)).created()).isFalse();
  }

  @Test
  void aValidOutputCompletesAndSettlesTheRealCost() {
    accepted("h");

    var done = run();

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().output()).isEqualTo("{\"score\":80}");
    assertThat(done.cost()).isEqualTo(InferenceCost.charged(new BigDecimal("0.015"), true));
    assertThat(done.payload()).isNull();
    assertThat(budget.events).containsExactly("reserve", "settle 0.015");
    assertThat(run()).isEqualTo(done);
    assertThat(model.invocations).isEqualTo(1);
  }

  @Test
  void anInvalidOrTruncatedOutputFailsKeepingTheOriginalTextAndPathErrors() {
    accepted("h");
    model.next = () -> InferenceTestDoubles.Model.reply("{\"score\":120,\"extra\":true}");
    var invalid = run();
    assertThat(invalid.detail().failureReason()).isEqualTo(FailureReason.SCHEMA_INVALID);
    assertThat(invalid.detail().output()).isEqualTo("{\"score\":120,\"extra\":true}");
    assertThat(invalid.detail().violations()).extracting(v -> v.pointer()).containsExactlyInAnyOrder("/score", "/extra");
    assertThat(invalid.cost().state()).isEqualTo(InferenceCost.State.CHARGED);

    operations.rows.clear();
    accepted("h");
    model.next = () -> new ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort.Reply(
        "{\"sco", true, BigDecimal.ONE, false);
    var truncated = run();
    assertThat(truncated.detail().failureReason()).isEqualTo(FailureReason.OUTPUT_TRUNCATED);
    assertThat(truncated.cost().measurement()).isEqualTo(InferenceCost.Measurement.ESTIMATED);

    operations.rows.clear();
    accepted("h");
    model.next = () -> InferenceTestDoubles.Model.reply("no es json");
    assertThat(run().detail().violations()).extracting(v -> v.message()).containsExactly("output is not valid JSON");
    operations.rows.clear();
    accepted("h");
    model.next = () -> InferenceTestDoubles.Model.reply(null);
    assertThat(run().detail().failureReason()).isEqualTo(FailureReason.SCHEMA_INVALID);
  }

  @Test
  void aProviderRejectionFailsWithoutChargeAndReleasesTheReservation() {
    accepted("h");
    model.next = () -> {
      throw new InferenceProviderRejectedException("400");
    };

    var failed = run();

    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.PROVIDER_ERROR);
    assertThat(failed.cost()).isEqualTo(InferenceCost.NONE);
    assertThat(budget.events).containsExactly("reserve", "release");
  }

  @Test
  void aTooLargeRequestFailsTerminallyWithItsOwnReasonAndTheNumbers() {
    accepted("h");
    model.next = () -> {
      throw new InferenceRequestTooLargeException("HTTP 413 (REQUEST_TOO_LARGE); proveedor: type=tokens", null);
    };

    var failed = run();

    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.REQUEST_TOO_LARGE);
    assertThat(failed.detail().failureMessage())
        .isEqualTo("El pedido supera el tamaño que admite el modelo: HTTP 413 (REQUEST_TOO_LARGE); proveedor: type=tokens");
    assertThat(failed.cost()).isEqualTo(InferenceCost.NONE);
    assertThat(budget.events).containsExactly("reserve", "release");
    assertThat(model.invocations).isEqualTo(1);
    assertThat(execute.execute(KEY)).contains(failed);
    assertThat(model.invocations).isEqualTo(1);
    assertThat(FailureReason.REQUEST_TOO_LARGE.detail())
        .isEqualTo("El pedido supera el tamaño que admite el modelo asignado.");
  }

  @Test
  void aRefusalWithoutGenerationWaitsWithoutChargeAndThenCompletesWithTheSameId() {
    accepted("h");
    model.next = () -> {
      throw new InferenceProviderUnavailableException(WaitReason.MODEL_UNAVAILABLE, new IllegalStateException("429"));
    };

    var waiting = run();

    assertThat(waiting.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(waiting.detail().waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);
    assertThat(waiting.cost()).isEqualTo(InferenceCost.NONE);
    assertThat(budget.held).doesNotContainKey(KEY);

    model.next = () -> InferenceTestDoubles.Model.reply("{\"score\":80}");
    var done = run();

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(model.invocations).isEqualTo(2);
    assertThat(budget.events).containsExactly("reserve", "release", "reserve", "settle 0.015");
  }

  @Test
  void theDailyCapOfTheGatewayFailsTheOperationInsteadOfWaiting() {
    accepted("h");
    model.next = () -> {
      throw new InferenceProviderUnavailableException(WaitReason.BUDGET_EXHAUSTED, new IllegalStateException("cap"));
    };

    var failed = run();

    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureReason()).isEqualTo(InferenceOperation.FailureReason.BUDGET_EXHAUSTED);
    assertThat(budget.held).isEmpty();
  }

  @Test
  void whileItsOwnBreakerIsOpenNothingIsReservedNorDispatched() {
    accepted("h");
    budget.held.clear();
    model.ready = false;

    var waiting = run();

    assertThat(waiting.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(waiting.detail().waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);
    assertThat(model.invocations).isZero();
    assertThat(budget.held).isEmpty();
  }

  @Test
  void anUnknownOutcomeKeepsTheReservationAndIsReconciledWithoutResending() {
    accepted("h");
    model.next = () -> {
      throw new InferenceOutcomeUnknownException("timeout");
    };
    var unknown = run();
    assertThat(unknown.status()).isEqualTo(InferenceStatus.OUTCOME_UNKNOWN);
    assertThat(unknown.cost()).isEqualTo(InferenceCost.uncertain(new BigDecimal("0.02")));
    assertThat(budget.held).containsKey(KEY);

    assertThat(run()).isEqualTo(unknown);
    assertThat(reconcile.reconcile(KEY)).contains(unknown);
    model.recorded = java.util.Optional.of(InferenceTestDoubles.Model.reply("{\"score\":70}"));
    var resolved = reconcile.reconcile(KEY).orElseThrow();

    assertThat(resolved.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(model.invocations).isEqualTo(1);
    assertThat(budget.held).doesNotContainKey(KEY);
    assertThat(reconcile.reconcile(KEY)).contains(resolved);
    assertThat(reconcile.reconcile(new ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey("x",
        UUID.randomUUID(), UUID.randomUUID()))).isEmpty();
  }

  @Test
  void beforeDispatchTheCourseAndTheBudgetAreCheckedAgain() {
    accepted("h");
    mode.set(CourseAiMode.UNKNOWN);
    var waiting = run();
    assertThat(waiting.detail().waitReason()).isEqualTo(WaitReason.COURSE_MODE_UNAVAILABLE);

    mode.set(CourseAiMode.AI_ENABLED);
    budget.held.clear();
    budget.available = false;
    var exhausted = run();
    assertThat(exhausted.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(exhausted.detail().failureReason()).isEqualTo(InferenceOperation.FailureReason.BUDGET_EXHAUSTED);

    budget.available = true;
    operations.rows.clear();
    accepted("h");
    assertThat(run().status()).isEqualTo(InferenceStatus.COMPLETED);

    operations.rows.clear();
    accepted("h");
    mode.set(CourseAiMode.NO_AI);
    assertThat(run().status()).isEqualTo(InferenceStatus.CANCELLED);
    assertThat(budget.events).endsWith("release");
    assertThat(execute.execute(new ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey("x",
        UUID.randomUUID(), UUID.randomUUID()))).isEmpty();
  }

  @Test
  void losingTheRaceToDispatchNeverCallsTheModelTwice() {
    accepted("h");
    var other = operations.rows.get(KEY).dispatched();
    operations.interloper = other;

    assertThat(run()).isEqualTo(other);
    assertThat(model.invocations).isZero();
  }

  @Test
  void losingTheRaceToDispatchAgainstACancellationReleasesTheReservation() {
    accepted("h");
    operations.interloper = operations.rows.get(KEY).cancelled();

    var result = run();

    assertThat(result.status()).isEqualTo(InferenceStatus.CANCELLED);
    assertThat(budget.events).containsExactly("reserve", "release");
    assertThat(budget.held).doesNotContainKey(KEY);
    assertThat(model.invocations).isZero();
  }

  @Test
  void onlyUndispatchedOperationsCanBeCancelledAndQueriesNeverRun() {
    accepted("h");
    assertThat(cancel.find(KEY).orElseThrow().status()).isEqualTo(InferenceStatus.ACCEPTED);
    assertThat(cancel.cancel(KEY).orElseThrow().status()).isEqualTo(InferenceStatus.CANCELLED);
    assertThat(budget.events).containsExactly("reserve", "release");
    assertThat(model.invocations).isZero();

    operations.rows.clear();
    accepted("h");
    run();
    assertThatThrownBy(() -> cancel.cancel(KEY)).isInstanceOf(InvalidInferenceTransition.class);
    assertThat(cancel.cancel(new ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey("x",
        UUID.randomUUID(), UUID.randomUUID()))).isEmpty();
  }

  @Test
  void aCancellationThatLosesTheRaceReturnsWhatWon() {
    accepted("h");
    var won = operations.rows.get(KEY).dispatched();
    operations.interloper = won;

    assertThat(cancel.cancel(KEY)).contains(won);
    assertThat(budget.events).containsExactly("reserve");
  }

  @Test
  void withoutAModelTheRequestIsRejectedAndAnAcceptedOneWaits() {
    model.available = false;
    assertThatThrownBy(() -> accepted("h")).isInstanceOf(InferenceRejectedException.class)
        .hasMessage("model_unavailable");
    assertThat(operations.rows).isEmpty();

    model.available = true;
    accepted("h");
    model.available = false;
    var waiting = run();

    assertThat(waiting.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(waiting.detail().waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);
    assertThat(model.invocations).isZero();
  }

  @Test
  void theModelRunIsKeptOnCompletedAndFailedOperations() {
    var facts = new ModelRun(new ModelRun.Model("fake", "m", "cfg-1"), new ModelRun.Usage(10, 5, true),
        ModelRun.FinishReason.LENGTH);
    accepted("h");
    model.next = () -> new InferenceModelPort.Reply("{\"score\":", true, BigDecimal.ONE, true, facts);

    var truncated = run();

    assertThat(truncated.detail().failureReason()).isEqualTo(FailureReason.OUTPUT_TRUNCATED);
    assertThat(truncated.detail().output()).isEqualTo("{\"score\":");
    assertThat(truncated.detail().run()).isEqualTo(facts);
  }

  @Test
  void aStaleDispatchIsReconciledAsUnknownWithoutResending() {
    accepted("h");
    operations.rows.put(KEY, operations.rows.get(KEY).dispatched());

    var unknown = reconcile.reconcile(KEY).orElseThrow();

    assertThat(unknown.status()).isEqualTo(InferenceStatus.OUTCOME_UNKNOWN);
    assertThat(unknown.cost().state()).isEqualTo(InferenceCost.State.UNCERTAIN);
    assertThat(model.invocations).isZero();

    var raced = InferenceOperation.accepted(KEY, "h", PAYLOAD).dispatched();
    operations.rows.put(KEY, raced);
    operations.interloper = raced.outcomeUnknown();
    assertThat(reconcile.reconcile(KEY).orElseThrow().status()).isEqualTo(InferenceStatus.OUTCOME_UNKNOWN);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.inference;

import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.KEY;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.PAYLOAD;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort.Route;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Prácticos retenidos por la política de la organización (fase 4a): se aceptan en WAITING con el motivo y
 * {@code ai_hold_until}, sin reservar presupuesto; esperan sin prorrogar el plazo y, vencido, fallan con
 * {@code AI_UNAVAILABLE_MANUAL}. */
class PracticalInferenceHoldTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final Duration HOLD = Duration.ofHours(72);
  private final ObjectMapper mapper = new ObjectMapper();
  private final InferenceTestDoubles.Operations operations = new InferenceTestDoubles.Operations();
  private final InferenceTestDoubles.Budget budget = new InferenceTestDoubles.Budget();
  private final InferenceTestDoubles.Model model = new InferenceTestDoubles.Model();
  private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
  private final Clock clock = new Clock() {
    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now.get();
    }
  };
  private final AcceptInference accept =
      new AcceptInference(operations, id -> CourseAiMode.AI_ENABLED, budget, mapper, model, clock);
  private final ExecuteInference execute = new ExecuteInference(
      new InferencePorts(operations, id -> CourseAiMode.AI_ENABLED, budget, model), mapper,
      new ProviderRetryWindow(Duration.ofMinutes(25), clock));
  private final ExpireHeldInference expiry = new ExpireHeldInference(operations, budget, clock);

  private InferenceOperation accepted() {
    return accept.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD)).operation();
  }

  @ParameterizedTest
  @EnumSource(value = WaitReason.class,
      names = {"TEACHER_KEY_UNAVAILABLE", "FUNCTION_OFF", "FUNCTION_REQUIRES_TEACHER_KEY"})
  void aRetainedFunctionIsAcceptedWaitingWithItsReasonAndDeadlineAndReservesNothing(WaitReason reason) {
    model.route = Route.held(reason, HOLD);
    // Hoy esto rechazaría con MODEL_UNAVAILABLE o BUDGET_EXHAUSTED.
    model.available = false;
    budget.available = false;

    var result = accept.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD));

    assertThat(result.created()).isTrue();
    assertThat(result.operation().status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(result.operation().detail().waitReason()).isEqualTo(reason);
    assertThat(result.operation().detail().aiHoldUntil()).isEqualTo(NOW.plus(HOLD));
    assertThat(operations.rows.get(KEY)).isEqualTo(result.operation());
    assertThat(budget.events).isEmpty();
  }

  @Test
  void withoutAPolicyAcceptingBehavesAsBefore() {
    var op = accepted();

    assertThat(op.status()).isEqualTo(InferenceStatus.ACCEPTED);
    assertThat(op.detail().aiHoldUntil()).isNull();
    assertThat(budget.events).containsExactly("reserve");
  }

  @Test
  void aPersonalKeyServesWithoutReservingTheOrganizationBudgetNorNeedingItsModel() {
    model.route = Route.PERSONAL;
    model.available = false;
    budget.available = false;

    var op = accepted();
    var done = execute.execute(KEY).orElseThrow();

    assertThat(op.status()).isEqualTo(InferenceStatus.ACCEPTED);
    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(budget.events).doesNotContain("reserve");
  }

  @Test
  void aHeldOperationKeepsWaitingWithoutExtendingItsDeadline() {
    model.route = Route.held(WaitReason.FUNCTION_OFF, HOLD);
    accepted();
    now.set(NOW.plus(Duration.ofHours(10)));

    var again = execute.execute(KEY).orElseThrow();

    assertThat(again.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(again.detail().aiHoldUntil()).isEqualTo(NOW.plus(HOLD));
    assertThat(model.invocations).isZero();
    assertThat(budget.held).isEmpty();
  }

  @Test
  void anOperationAcceptedBeforeThePolicyRetainedItIsHeldAndItsReservationReleased() {
    accepted();
    assertThat(budget.held).containsKey(KEY);
    model.route = Route.held(WaitReason.FUNCTION_REQUIRES_TEACHER_KEY, HOLD);

    var held = execute.execute(KEY).orElseThrow();

    assertThat(held.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(held.detail().aiHoldUntil()).isEqualTo(NOW.plus(HOLD));
    assertThat(budget.held).isEmpty();
  }

  @Test
  void whenThePolicyServesAgainTheHeldOperationRunsAndTheHoldIsGone() {
    model.route = Route.held(WaitReason.TEACHER_KEY_UNAVAILABLE, HOLD);
    accepted();
    model.route = Route.ORGANIZATION;

    var done = execute.execute(KEY).orElseThrow();

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(done.detail().aiHoldUntil()).isNull();
    assertThat(model.invocations).isEqualTo(1);
  }

  @Test
  void anExpiredHoldFailsWithAiUnavailableManualAndReleasesTheReservation() {
    model.route = Route.held(WaitReason.FUNCTION_OFF, HOLD);
    accepted();
    budget.held.put(KEY, java.math.BigDecimal.ONE);
    now.set(NOW.plus(HOLD).plusSeconds(1));

    assertThat(expiry.expire(KEY)).isTrue();

    var failed = operations.rows.get(KEY);
    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.AI_UNAVAILABLE_MANUAL);
    assertThat(failed.payload()).isNull();
    assertThat(budget.held).isEmpty();
    assertThat(model.invocations).isZero();
  }

  @Test
  void aHoldThatHasNotExpiredAnUnheldWaitAndATerminalOperationAreLeftAlone() {
    model.route = Route.held(WaitReason.FUNCTION_OFF, HOLD);
    accepted();
    now.set(NOW.plus(HOLD).minusSeconds(1));
    assertThat(expiry.expire(KEY)).isFalse();
    assertThat(operations.rows.get(KEY).status()).isEqualTo(InferenceStatus.WAITING);

    operations.rows.put(KEY, InferenceOperation.accepted(KEY, "h", PAYLOAD).waiting(WaitReason.BUDGET_EXHAUSTED));
    now.set(NOW.plus(Duration.ofDays(30)));
    assertThat(expiry.expire(KEY)).isFalse();

    operations.rows.put(KEY, InferenceOperation.accepted(KEY, "h", PAYLOAD).cancelled());
    assertThat(expiry.expire(KEY)).isFalse();
    assertThat(expiry.expire(new ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey("x", KEY.courseCohortId(),
        java.util.UUID.randomUUID()))).isFalse();
  }

  @Test
  void aLostRaceOnExpiryDoesNotTouchTheBudgetNorOverwriteTheWinner() {
    model.route = Route.held(WaitReason.FUNCTION_OFF, HOLD);
    var held = accepted();
    now.set(NOW.plus(HOLD).plusSeconds(1));
    operations.interloper = held.cancelled();

    assertThat(expiry.expire(KEY)).isFalse();

    assertThat(operations.rows.get(KEY).status()).isEqualTo(InferenceStatus.CANCELLED);
    assertThat(budget.events).isEmpty();
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Detail;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Máquina de estados y operación inmutable de la inferencia. */
class InferenceOperationTest {
  private static final InferenceKey KEY = new InferenceKey("svc", UUID.randomUUID(), UUID.randomUUID());
  private static final InferenceOperation.Payload PAYLOAD =
      new InferenceOperation.Payload("i", "x", "{}", new BigDecimal("0.02"));

  private static InferenceOperation accepted() {
    return InferenceOperation.accepted(KEY, "hash", PAYLOAD);
  }

  @ParameterizedTest
  @EnumSource(InferenceStatus.class)
  void terminalStatesGoNowhereAndOnlyUndispatchedOrUnknownOnesCancel(InferenceStatus from) {
    for (InferenceStatus to : InferenceStatus.values()) {
      boolean allowed = InferenceStateMachine.allows(from, to);
      if (from.terminal()) {
        assertThat(allowed).as(from + "->" + to).isFalse();
      }
      if (to == InferenceStatus.CANCELLED) {
        assertThat(allowed).isEqualTo(from == InferenceStatus.ACCEPTED || from == InferenceStatus.WAITING
            || from == InferenceStatus.OUTCOME_UNKNOWN);
      }
      if (to == InferenceStatus.DISPATCHED && from == InferenceStatus.OUTCOME_UNKNOWN) {
        assertThat(allowed).as("lo incierto nunca se redespacha").isFalse();
      }
    }
  }

  @Test
  void anInvalidTransitionSaysWhereItCameFromAndWhereItWent() {
    var error = new InvalidInferenceTransition(InferenceStatus.COMPLETED, InferenceStatus.DISPATCHED);
    assertThatThrownBy(() -> InferenceStateMachine.require(InferenceStatus.COMPLETED, InferenceStatus.DISPATCHED))
        .isInstanceOf(InvalidInferenceTransition.class).hasMessage(error.getMessage());
    assertThat(error.current()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(error.target()).isEqualTo(InferenceStatus.DISPATCHED);
  }

  @Test
  void theHappyPathDropsTheRequestOnceFinished() {
    var dispatched = accepted().waiting(WaitReason.BUDGET_EXHAUSTED).waiting(WaitReason.COURSE_MODE_UNAVAILABLE)
        .dispatched();
    var done = dispatched.completed("{}", InferenceCost.charged(BigDecimal.ONE, true));

    assertThat(dispatched.payload()).isEqualTo(PAYLOAD);
    assertThat(done.payload()).isNull();
    assertThat(done.detail().output()).isEqualTo("{}");
    assertThat(done.status().terminal()).isTrue();
  }

  @Test
  void aDispatchTheProviderDidNotServeWaitsAgainKeepingTheRequestButAnUnknownOneNever() {
    var again = accepted().dispatched().waiting(WaitReason.MODEL_UNAVAILABLE);

    assertThat(again.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(again.payload()).isEqualTo(PAYLOAD);
    assertThat(again.dispatched().status()).isEqualTo(InferenceStatus.DISPATCHED);
    assertThat(InferenceStateMachine.allows(InferenceStatus.OUTCOME_UNKNOWN, InferenceStatus.WAITING)).isFalse();
  }

  @Test
  void failuresNeedAReasonAndUnknownOutcomesCarryAnUncertainEstimate() {
    var dispatched = accepted().dispatched();
    assertThatThrownBy(() -> dispatched.failed(null, InferenceCost.NONE)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> dispatched.failed(new Detail(null, null, null, null), InferenceCost.NONE))
        .isInstanceOf(IllegalArgumentException.class);

    var unknown = dispatched.outcomeUnknown();
    assertThat(unknown.cost()).isEqualTo(InferenceCost.uncertain(new BigDecimal("0.02")));
    var failed = unknown.failed(new Detail(null, FailureReason.SCHEMA_INVALID, "x",
        new ArrayList<>(List.of(new SchemaViolation("", "bad")))), InferenceCost.charged(BigDecimal.ONE, false));
    assertThat(failed.detail().violations()).hasSize(1);
    assertThatThrownBy(() -> failed.detail().violations().clear()).isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> failed.cancelled()).isInstanceOf(InvalidInferenceTransition.class);
  }

  @Test
  void invalidOperationsCostsKeysAndPayloadsAreRejected() {
    assertThatThrownBy(() -> new InferenceOperation(null, "h", InferenceStatus.ACCEPTED, PAYLOAD, null,
        InferenceCost.NONE)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceOperation(KEY, " ", InferenceStatus.ACCEPTED, PAYLOAD, null,
        InferenceCost.NONE)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceOperation(KEY, "h", null, PAYLOAD, null, InferenceCost.NONE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceOperation(KEY, "h", InferenceStatus.ACCEPTED, PAYLOAD, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceOperation(KEY, "h", InferenceStatus.WAITING, null, null,
        InferenceCost.NONE)).isInstanceOf(IllegalArgumentException.class);
    assertThat(new InferenceOperation(KEY, "h", InferenceStatus.CANCELLED, null, null, InferenceCost.NONE).detail())
        .isNotNull();

    assertThatThrownBy(() -> new InferenceCost(null, null, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceCost(InferenceCost.State.CHARGED, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceCost(InferenceCost.State.UNCERTAIN, BigDecimal.ONE, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> InferenceCost.charged(BigDecimal.valueOf(-1), true))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> new InferenceKey(" ", UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceKey(null, UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceKey("s", null, UUID.randomUUID())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceKey("s", UUID.randomUUID(), null)).isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> new InferenceOperation.Payload("i", "x", " ", BigDecimal.ONE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceOperation.Payload("i", "x", null, BigDecimal.ONE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceOperation.Payload("i", "x", "{}", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceOperation.Payload("i", "x", "{}", BigDecimal.valueOf(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}

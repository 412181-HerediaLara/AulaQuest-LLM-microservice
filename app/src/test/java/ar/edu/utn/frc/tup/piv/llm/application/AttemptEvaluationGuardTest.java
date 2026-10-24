package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationExecution;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class AttemptEvaluationGuardTest {

  private final AttemptEvaluationGuard guard = new AttemptEvaluationGuard();
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          new ObjectMapper().createArrayNode());

  @Test
  void workThatSucceedsDoesNotRequireAConnectionOrSavepoint() {
    var ran = new AtomicBoolean();

    guard.run(attempt, () -> ran.set(true));

    assertThat(ran).isTrue();
  }

  @Test
  void workThatFailsWithoutADurableOutcomeIsRethrownForRedelivery() {
    assertThatThrownBy(() -> guard.run(
        attempt,
        () -> {
          throw new IllegalStateException("DB error");
        })).isInstanceOf(IllegalStateException.class).hasMessage("DB error");
  }

  @Test
  void ifTheAttemptCannotBeQueuedTheFailureIsNotSwallowed() {
    var failure = new IllegalStateException("queue down");

    assertThatThrownBy(
            () ->
                guard.run(
                    attempt,
                    () -> {
                      throw failure;
                    }))
        .isSameAs(failure);
  }

  @Test
  void aLostClaimIsNeverConvertedIntoAnUnfencedDeferral() {
    var lost = new EvaluationExecution.LostClaim();
    assertThatThrownBy(() -> guard.run(attempt, () -> {
      throw lost;
    })).isSameAs(lost);
  }
}

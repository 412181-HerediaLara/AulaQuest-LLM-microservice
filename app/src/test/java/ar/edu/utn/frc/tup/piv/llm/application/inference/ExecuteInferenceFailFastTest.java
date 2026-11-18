package ar.edu.utn.frc.tup.piv.llm.application.inference;

import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.KEY;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.PAYLOAD;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** An operation never stays dispatched or waiting without a deadline when nothing can grade it. */
class ExecuteInferenceFailFastTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final InferenceTestDoubles.Operations operations = new InferenceTestDoubles.Operations();
  private final InferenceTestDoubles.Budget budget = new InferenceTestDoubles.Budget();
  private final InferenceTestDoubles.Model model = new InferenceTestDoubles.Model();
  private final AcceptInference accept =
      new AcceptInference(operations, id -> CourseAiMode.AI_ENABLED, budget, mapper, model);
  private final ExecuteInference execute = new ExecuteInference(
      new InferencePorts(operations, id -> CourseAiMode.AI_ENABLED, budget, model), mapper);

  @Test
  void anUnavailableFallbackFailsTheOperationInsteadOfLeavingItDispatched() {
    accept.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD));
    model.next = () -> {
      throw FunctionUnavailableException.teacherKeyFailed();
    };

    var failed = execute.execute(KEY).orElseThrow();

    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.AI_UNAVAILABLE);
    assertThat(failed.cost().state().name()).isEqualTo("NOT_CHARGED");
    assertThat(budget.held).isEmpty();
  }

  @Test
  void anExhaustedPracticalBudgetFailsInsteadOfWaiting() {
    accept.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD));
    budget.held.clear();
    budget.available = false;

    var failed = execute.execute(KEY).orElseThrow();

    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.BUDGET_EXHAUSTED);
    assertThat(failed.detail().waitReason()).isNull();
    assertThat(model.invocations).isZero();
  }

  @Test
  void aTeacherKeyRouteIsNeverStoppedByTheseCaps() {
    model.route = InferenceModelPort.Route.PERSONAL;
    accept.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD));
    budget.available = false;

    var done = execute.execute(KEY).orElseThrow();

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(budget.events).doesNotContain("reserve");
  }

  @Test
  void cancellingAnUnknownOperationReleasesItsReservation() {
    var cancel = new CancelInference(operations, budget);
    accept.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD));
    model.next = () -> {
      throw new InferenceOutcomeUnknownException("timeout");
    };
    assertThat(execute.execute(KEY).orElseThrow().status()).isEqualTo(InferenceStatus.OUTCOME_UNKNOWN);
    assertThat(budget.held).containsKey(KEY);

    var cancelled = cancel.cancel(KEY).orElseThrow();

    assertThat(cancelled.status()).isEqualTo(InferenceStatus.CANCELLED);
    assertThat(budget.held).isEmpty();
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.inference;

import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.KEY;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.PAYLOAD;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun.Credential;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun.FallbackReason;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** A teacher key route reserves nothing, so what the organization spends when it grades in its
 * place is written to the course budget after the fact. */
class ExecuteInferenceFallbackChargeTest {
  private static final BigDecimal COST = new BigDecimal("0.015");

  private final ObjectMapper mapper = new ObjectMapper();
  private final InferenceTestDoubles.Operations operations = new InferenceTestDoubles.Operations();
  private final InferenceTestDoubles.Budget budget = new InferenceTestDoubles.Budget();
  private final InferenceTestDoubles.Model model = new InferenceTestDoubles.Model();
  private final AcceptInference accept =
      new AcceptInference(operations, id -> CourseAiMode.AI_ENABLED, budget, mapper, model);
  private final ExecuteInference execute = new ExecuteInference(
      new InferencePorts(operations, id -> CourseAiMode.AI_ENABLED, budget, model), mapper);

  private void personalRouteAnsweredBy(Credential credential) {
    model.route = InferenceModelPort.Route.PERSONAL;
    model.next = () -> new InferenceModelPort.Reply("{\"score\":80}", false, COST, true,
        new ModelRun(null, null, null, credential));
    accept.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD));
  }

  @Test
  void aFallbackAfterATeacherKeyFailureIsChargedToTheCourse() {
    personalRouteAnsweredBy(Credential.organization(FallbackReason.TEACHER_KEY_REJECTED));

    var done = execute.execute(KEY).orElseThrow();

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(budget.recorded).containsEntry(KEY, COST);
    assertThat(budget.events).doesNotContain("reserve");
  }

  @Test
  void theTeacherKeyGradingIsNotChargedToTheOrganization() {
    personalRouteAnsweredBy(Credential.personal());

    assertThat(execute.execute(KEY).orElseThrow().status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(budget.recorded).isEmpty();
  }

  @Test
  void aReplyWithoutCredentialInformationIsNotRecordedOnThePersonalRoute() {
    model.route = InferenceModelPort.Route.PERSONAL;
    accept.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD));

    assertThat(execute.execute(KEY).orElseThrow().status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(budget.recorded).isEmpty();
  }

  @Test
  void anOrganizationRouteIsSettledAsAlwaysAndNotRecordedTwice() {
    model.next = () -> new InferenceModelPort.Reply("{\"score\":80}", false, COST, true,
        new ModelRun(null, null, null, Credential.organization(null)));
    accept.accept(new AcceptInference.Command(KEY, "h", true, PAYLOAD));

    assertThat(execute.execute(KEY).orElseThrow().status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(budget.recorded).isEmpty();
    assertThat(budget.events).contains("reserve", "settle " + COST);
  }

  @Test
  void aFailureRecordingTheSpendNeverFailsTheGrading() {
    budget.recordFails = true;
    personalRouteAnsweredBy(Credential.organization(FallbackReason.TEACHER_KEY_UNAVAILABLE));

    var done = execute.execute(KEY).orElseThrow();

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(budget.recorded).isEmpty();
  }
}

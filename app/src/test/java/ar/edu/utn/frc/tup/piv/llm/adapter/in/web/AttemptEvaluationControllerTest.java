package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.EvaluationReadAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.LearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.service.LearnerEvaluationQueryService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class AttemptEvaluationControllerTest {
  private final LearnerEvaluationQueryService evaluations = mock(LearnerEvaluationQueryService.class);
  private final EvaluationReadAuthorization authorization = mock(EvaluationReadAuthorization.class);
  private final AttemptEvaluationController controller =
      new AttemptEvaluationController(evaluations, authorization);
  private final UUID attemptId = UUID.randomUUID();

  @Test
  void returnsTheEvaluationOfTheDelegatedLearner() {
    UUID learner = UUID.randomUUID();
    when(authorization.require()).thenReturn(new CallerIdentity("practice-service", learner, "r", "t"));
    var view = new LearnerEvaluation(attemptId, UUID.randomUUID(),
        new LearnerEvaluation.Summary(70, UUID.randomUUID(), Instant.now()), null, List.of());
    when(evaluations.findForLearner(attemptId, learner)).thenReturn(Optional.of(view));

    var result = controller.evaluation(attemptId);

    assertThat(result.attemptId()).isEqualTo(attemptId);
    assertThat(result.courseCohortId()).isEqualTo(view.courseCohortId());
    assertThat(result.score()).isEqualTo(70);
    assertThat(result.rubricVersionId()).isEqualTo(view.summary().rubricVersionId());
    assertThat(result.evaluatedAt()).isEqualTo(view.summary().evaluatedAt());
    assertThat(result.dimensions()).isEmpty();
  }

  @Test
  void aMissingOrForeignEvaluationIsTheSame404() {
    UUID learner = UUID.randomUUID();
    when(authorization.require()).thenReturn(new CallerIdentity("practice-service", learner, "r", "t"));
    when(evaluations.findForLearner(attemptId, learner)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.evaluation(attemptId))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.NOT_FOUND);
          assertThat(e.getMessage()).isEqualTo(AttemptEvaluationController.NOT_FOUND);
          assertThat(e.code()).isEqualTo("LLM_EVALUATION_NOT_FOUND");
          assertThat(e.params()).containsEntry("attemptId", attemptId.toString());
        });
  }

  @Test
  void withoutADelegatedLearnerItIsUnauthorized() {
    when(authorization.require()).thenReturn(new CallerIdentity("practice-service", null, "r", "t"));

    assertThatThrownBy(() -> controller.evaluation(attemptId))
        .isInstanceOfSatisfying(CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.UNAUTHORIZED);
              assertThat(e.code()).isEqualTo("LLM_DELEGATED_IDENTITY_INVALID");
            });
  }
}

package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationOwner;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedLearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.LearnerEvaluationQueryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LearnerEvaluationQueryServiceTest {
  private final PublishedEvaluationQueryPort published = mock(PublishedEvaluationQueryPort.class);
  private final EvaluationCorrectionPort corrections = mock(EvaluationCorrectionPort.class);
  private final EvaluationDoubtPort doubts = mock(EvaluationDoubtPort.class);
  private final LearnerEvaluationQueryService service =
      new LearnerEvaluationQueryService(published, new ObjectMapper(), corrections, doubts);

  private final UUID evaluationId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID learnerId = UUID.randomUUID();

  private void storedEvaluation() {
    storedEvaluation("[{\"role\":\"user\",\"content\":\"hola\"}]",
        Map.of("diseño", "capas claras", "tests", "pocos casos"));
  }

  private void storedEvaluation(String transcript, Map<String, String> justifications) {
    var evaluation = new PublishedLearnerEvaluation(
        new PublishedLearnerEvaluation.Identity(
            evaluationId, attemptId, learnerId, UUID.randomUUID()),
        new PublishedLearnerEvaluation.Result(
            74, UUID.randomUUID(), Instant.parse("2026-10-03T10:00:00Z")),
        transcript,
        justifications,
        List.of(
            new PublishedLearnerEvaluation.Dimension("diseño", "Diseño", new java.math.BigDecimal("60.00"), 80),
            new PublishedLearnerEvaluation.Dimension("tests", "Testing", new java.math.BigDecimal("40.00"), 65)));
    when(published.findForLearner(attemptId)).thenReturn(Optional.of(evaluation));
  }

  @Test
  void theLearnerSeesTheTranscriptTheBreakdownAndTheJustifications() {
    storedEvaluation();
    var view = service.findForLearner(attemptId, learnerId).orElseThrow();

    assertThat(view.summary().score()).isEqualTo(74);
    assertThat(view.transcript().get(0).get("content").asText()).isEqualTo("hola");
    assertThat(view.dimensions()).extracting("key").containsExactly("diseño", "tests");
    assertThat(view.dimensions().get(0).justification()).isEqualTo("capas claras");
    assertThat(view.dimensions().get(1).weight()).isEqualByComparingTo("40");
  }

  @Test
  void theCurrentScoreIsTheLastCorrectedOneAndIsAbsentWithoutCorrections() {
    storedEvaluation();
    assertThat(service.findForLearner(attemptId, learnerId).orElseThrow().summary().currentScore()).isNull();

    when(corrections.findCurrentScore(evaluationId)).thenReturn(Optional.of(88));
    var view = service.findForLearner(attemptId, learnerId).orElseThrow();

    assertThat(view.summary().score()).isEqualTo(74);
    assertThat(view.summary().currentScore()).isEqualTo(88);
  }

  @Test
  void anotherLearnersAttemptLooksLikeItDoesNotExist() {
    storedEvaluation();

    assertThat(service.findForLearner(attemptId, UUID.randomUUID())).isEmpty();
    assertThat(service.findForLearner(UUID.randomUUID(), learnerId)).isEmpty();
  }

  @Test
  void anEvaluationFromBeforeTheExplanationShowsTheBreakdownWithoutJustifications() {
    storedEvaluation();
    storedEvaluation(null, Map.of());

    var view = service.findForLearner(attemptId, learnerId).orElseThrow();

    assertThat(view.transcript()).isNull();
    assertThat(view.dimensions()).allSatisfy(dim -> assertThat(dim.justification()).isNull());
  }

  @Test
  void theOwnerIsReturnedOnlyToItsLearnerWithTheRowOrganization() {
    UUID organization = UUID.randomUUID();
    when(published.findOwnerByAttempt(attemptId))
        .thenReturn(Optional.of(new PublishedEvaluationOwner(learnerId, organization)));

    assertThat(service.ownerFor(attemptId, learnerId))
        .contains(new PublishedEvaluationOwner(learnerId, organization));
    assertThat(service.ownerFor(attemptId, UUID.randomUUID())).isEmpty();
  }

  @Test
  void aHeldGradeShowsOnlyThatItIsUnderReviewWithNoScoreTranscriptNorBreakdown() {
    storedEvaluation();
    when(doubts.isUnderReview(attemptId)).thenReturn(true);
    when(corrections.findCurrentScore(evaluationId)).thenReturn(Optional.of(99));

    var view = service.findForLearner(attemptId, learnerId).orElseThrow();

    assertThat(view.reviewState()).isEqualTo("UNDER_REVIEW");
    assertThat(view.summary()).isNull();
    assertThat(view.transcript()).isNull();
    assertThat(view.dimensions()).isEmpty();
    org.mockito.Mockito.verifyNoInteractions(corrections);
  }

  @Test
  void aHeldGradeOfAnotherLearnerStillLooksLikeItDoesNotExist() {
    storedEvaluation();
    when(doubts.isUnderReview(attemptId)).thenReturn(true);

    assertThat(service.findForLearner(attemptId, UUID.randomUUID())).isEmpty();
  }

  @Test
  void aPublishedGradeCarriesNoReviewState() {
    storedEvaluation();

    assertThat(service.findForLearner(attemptId, learnerId).orElseThrow().reviewState()).isNull();
  }
}

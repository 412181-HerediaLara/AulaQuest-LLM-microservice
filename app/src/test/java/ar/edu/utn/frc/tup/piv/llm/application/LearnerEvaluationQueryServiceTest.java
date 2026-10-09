package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.DimensionRow;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.EvaluationExplanation;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRows;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.LearnerEvaluationQueryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LearnerEvaluationQueryServiceTest {
  private final PublishedEvaluationRepository published = mock(PublishedEvaluationRepository.class);
  private final EvaluationCorrectionPort corrections = mock(EvaluationCorrectionPort.class);
  private final LearnerEvaluationQueryService service =
      new LearnerEvaluationQueryService(published, new ObjectMapper(), corrections);

  private final UUID evaluationId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID learnerId = UUID.randomUUID();

  private void storedEvaluation() {
    var row = PublishedEvaluationRows.flat(
        evaluationId, attemptId, UUID.randomUUID(), learnerId, UUID.randomUUID(), "MODULAR_CUSTOM",
        "fake", "fake-evaluator-v1", "a".repeat(64), "evaluator-v2", "b".repeat(64), 74,
        Instant.parse("2026-10-03T10:00:00Z"),
        List.of(
            new DimensionRow(null, "diseño", "Diseño", new BigDecimal("60.00"), 1, 80),
            new DimensionRow(null, "tests", "Testing", new BigDecimal("40.00"), 2, 65)));
    when(published.findByAttempt(attemptId)).thenReturn(Optional.of(row));
  }

  @Test
  void theLearnerSeesTheTranscriptTheBreakdownAndTheJustifications() {
    storedEvaluation();
    when(published.findExplanation(evaluationId)).thenReturn(Optional.of(new EvaluationExplanation(
        new BigDecimal("0.80"), "PROMPT INTERNO", Map.of("diseño", "capas claras", "tests", "pocos casos"),
        "[{\"role\":\"user\",\"content\":\"hola\"}]", null)));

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
    when(published.findExplanation(evaluationId)).thenReturn(Optional.empty());

    var view = service.findForLearner(attemptId, learnerId).orElseThrow();

    assertThat(view.transcript()).isNull();
    assertThat(view.dimensions()).allSatisfy(dim -> assertThat(dim.justification()).isNull());
  }
}

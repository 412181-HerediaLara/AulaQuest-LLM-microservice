package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La compuerta de evidencia: el candado va primero y cada duplicado cierra su fila a su manera. */
class AttemptEvidenceGateTest {

  private final AttemptEvaluationLookupPort published = mock(AttemptEvaluationLookupPort.class);
  private final EvaluationOutcomeRecorder outcomes = mock(EvaluationOutcomeRecorder.class);
  private final AttemptEvidenceGate gate = new AttemptEvidenceGate(published, outcomes);
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          new ObjectMapper().createArrayNode().add("hola"));

  @Test
  void theAttemptIsLockedBeforeAnythingIsReadOrWritten() {
    gate.resolve(attempt);

    var order = inOrder(published, outcomes);
    order.verify(published).lockAttempt(attempt.attemptId());
    order.verify(published).alreadyEvaluated(attempt.attemptId());
    order.verify(outcomes).notEvaluatedAlreadyPublished(attempt.attemptId());
  }

  @Test
  void anAlreadyScoredAttemptIsSuppressedAndItsDeferredRowClosedAsScored() {
    when(published.alreadyEvaluated(attempt.attemptId())).thenReturn(true);

    var admission = gate.resolve(attempt);

    assertThat(admission.closedAs()).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(outcomes).recordAlreadyScored(attempt.attemptId());
    verify(outcomes, never()).recordNotEvaluated(any(), any());
  }

  @Test
  void anAttemptAlreadyClosedWithoutScoreIsNotPublishedAgainNorCountedAsScored() {
    when(outcomes.notEvaluatedAlreadyPublished(attempt.attemptId())).thenReturn(true);

    var admission = gate.resolve(attempt);

    assertThat(admission.closedAs()).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(outcomes).recordAlreadyNotEvaluated(attempt.attemptId());
    verify(outcomes, never()).recordAlreadyScored(any());
    verify(outcomes, never()).recordNotEvaluated(any(), any());
  }

  @Test
  void anAttemptWithEvidenceIsLeftToTheEvaluation() {
    var admission = gate.resolve(attempt);

    assertThat(admission.closed()).isFalse();
    assertThat(admission.usable()).isNotNull();
  }

  @Test
  void aCourseWithoutAiIsClosedUnderTheAttemptLockWithoutLookingAtItsEvidence() {
    when(outcomes.skipWithoutAi(any(), any())).thenReturn(EvaluationOutcome.SKIPPED_NO_AI);

    var admission = gate.resolve(attempt, EvaluationEngine.NONE);

    assertThat(admission.closedAs()).isEqualTo(EvaluationOutcome.SKIPPED_NO_AI);
    // El candado va primero y después se descartan los duplicados, como siempre.
    var order = inOrder(published, outcomes);
    order.verify(published).lockAttempt(attempt.attemptId());
    order.verify(published).alreadyEvaluated(attempt.attemptId());
    order.verify(outcomes).notEvaluatedAlreadyPublished(attempt.attemptId());
    order.verify(outcomes).skipWithoutAi(any(), any());
    verify(outcomes, never()).recordNotEvaluated(any(), any());
  }

  @Test
  void anAttemptAlreadyScoredIsNotSkippedAgainWhenItsCourseTurnsWithoutAi() {
    when(published.alreadyEvaluated(attempt.attemptId())).thenReturn(true);

    var admission = gate.resolve(attempt, EvaluationEngine.NONE);

    assertThat(admission.closedAs()).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(outcomes).recordAlreadyScored(attempt.attemptId());
    verify(outcomes, never()).skipWithoutAi(any(), any());
  }

  @Test
  void anAttemptAlreadyClosedWithoutScoreIsNotSkippedAgainEither() {
    when(outcomes.notEvaluatedAlreadyPublished(attempt.attemptId())).thenReturn(true);

    var admission = gate.resolve(attempt, EvaluationEngine.NONE);

    assertThat(admission.closedAs()).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(outcomes).recordAlreadyNotEvaluated(attempt.attemptId());
    verify(outcomes, never()).skipWithoutAi(any(), any());
  }

  @Test
  void anyOtherEngineGoesThroughTheUsualEvidenceCheck() {
    var admission = gate.resolve(attempt, EvaluationEngine.RULES);

    assertThat(admission.closed()).isFalse();
    verify(published).lockAttempt(attempt.attemptId());
    verify(outcomes, never()).skipWithoutAi(any(), any());
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.EvaluationRow;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La compuerta de evidencia: el candado va primero y cada duplicado cierra su fila a su manera. */
class AttemptEvidenceGateTest {

  private final PublishedEvaluationRepository published = mock(PublishedEvaluationRepository.class);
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
    order.verify(published).findByAttempt(attempt.attemptId());
    order.verify(outcomes).notEvaluatedAlreadyPublished(attempt.attemptId());
  }

  @Test
  void anAlreadyScoredAttemptIsSuppressedAndItsDeferredRowClosedAsScored() {
    when(published.findByAttempt(attempt.attemptId()))
        .thenReturn(Optional.of(mock(EvaluationRow.class)));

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
}

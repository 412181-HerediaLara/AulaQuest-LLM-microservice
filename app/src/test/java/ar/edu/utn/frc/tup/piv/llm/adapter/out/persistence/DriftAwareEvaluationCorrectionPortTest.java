package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrectionRecorded;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class DriftAwareEvaluationCorrectionPortTest {
  private final EvaluationCorrectionRepository delegate = mock(EvaluationCorrectionRepository.class);
  private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
  private final DriftAwareEvaluationCorrectionPort port = new DriftAwareEvaluationCorrectionPort(delegate, publisher);
  private final UUID evaluation = UUID.randomUUID();
  private final EvaluationCorrection correction = new EvaluationCorrection(
      UUID.randomUUID(),
      new EvaluationCorrection.Target(evaluation, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
      new EvaluationCorrection.Decision(
          null, UUID.randomUUID(), CorrectionOrigin.APPEAL, CorrectionOutcome.CORRECTED, "motivo"),
      new ScoreSnapshot(80, Map.of("clarity", 80)),
      new ScoreSnapshot(70, Map.of("clarity", 70)),
      null);

  @Test
  void aSavedCorrectionIsAnnouncedOnce() {
    when(delegate.insert(correction)).thenReturn(Optional.of(correction));

    assertThat(port.insert(correction)).contains(correction);

    verify(publisher).publishEvent(new EvaluationCorrectionRecorded(correction));
  }

  @Test
  void anAppealAlreadyResolvedSavesNothingAndAnnouncesNothing() {
    when(delegate.insert(correction)).thenReturn(Optional.empty());

    assertThat(port.insert(correction)).isEmpty();

    verifyNoInteractions(publisher);
  }

  @Test
  void everythingElseGoesStraightToThePersistence() {
    when(delegate.findLatest(evaluation)).thenReturn(Optional.of(correction));
    when(delegate.findAll(evaluation)).thenReturn(List.of(correction));
    when(delegate.findCurrentScore(evaluation)).thenReturn(Optional.of(70));

    port.lock(evaluation);

    verify(delegate).lock(evaluation);
    assertThat(port.findLatest(evaluation)).contains(correction);
    assertThat(port.findAll(evaluation)).containsExactly(correction);
    assertThat(port.findCurrentScore(evaluation)).contains(70);
    verifyNoInteractions(publisher);
  }
}

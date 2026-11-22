package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrectionRecorded;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationDriftListenerTest {
  private final CalibrationDriftMonitor monitor = mock(CalibrationDriftMonitor.class);
  private final CalibrationDriftListener listener = new CalibrationDriftListener(monitor);
  private final EvaluationCorrection correction = new EvaluationCorrection(
      UUID.randomUUID(),
      new EvaluationCorrection.Target(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
      new EvaluationCorrection.Decision(
          null, UUID.randomUUID(), CorrectionOrigin.APPEAL, CorrectionOutcome.UPHELD, "motivo"),
      new ScoreSnapshot(80, Map.of("clarity", 80)),
      new ScoreSnapshot(80, Map.of("clarity", 80)),
      null);

  @Test
  void passesTheConfirmedCorrectionToTheMonitor() {
    listener.onCorrectionRecorded(new EvaluationCorrectionRecorded(correction));

    verify(monitor).onCorrection(correction);
  }

  @Test
  void aFailureMeasuringNeverBreaksTheTeacherCorrection() {
    doThrow(new IllegalStateException("db caída")).when(monitor).onCorrection(correction);

    assertThatCode(() -> listener.onCorrectionRecorded(new EvaluationCorrectionRecorded(correction)))
        .doesNotThrowAnyException();
  }
}

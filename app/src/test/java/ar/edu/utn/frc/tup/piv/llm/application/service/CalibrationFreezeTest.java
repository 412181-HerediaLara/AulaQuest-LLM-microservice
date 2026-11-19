package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationRubricChoice.Choice;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** R5(c): el congelado de la calibración depende de que el intento se haya evaluado con ella, no de
 * que su nota haya llegado ya al alumno. Una nota retenida por la duda de la IA cuenta como
 * calificada: quien la guarda llama a {@code onFirstGradedAttempt} igual que con una publicada. */
class CalibrationFreezeTest {
  private final CalibratedRubricPort calibrated = mock(CalibratedRubricPort.class);
  private final UUID course = UUID.randomUUID();
  private final UUID challenge = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();

  private ClosedAttempt attempt(UUID challengeId) {
    return new ClosedAttempt(attempt, course, UUID.randomUUID(), challengeId, null);
  }

  @Test
  void aHeldAttemptEvaluatedWithACalibrationFreezesTheChallengeOnThatRun() {
    when(calibrated.freezeOnFirstGradedAttempt(course, challenge, attempt, run)).thenReturn(true);

    CalibrationFreeze.of(calibrated).onFirstGradedAttempt(attempt(challenge), new Choice(UUID.randomUUID(), run, false));

    verify(calibrated).freezeOnFirstGradedAttempt(course, challenge, attempt, run);
  }

  @Test
  void withoutChallengeOrCalibrationNothingIsFrozen() {
    CalibrationFreeze.of(calibrated).onFirstGradedAttempt(attempt(null), new Choice(UUID.randomUUID(), run, false));
    CalibrationFreeze.of(calibrated).onFirstGradedAttempt(attempt(challenge), new Choice(UUID.randomUUID(), null, false));

    verify(calibrated, never()).freezeOnFirstGradedAttempt(any(), any(), any(), any());
  }

  @Test
  void aFailureToFreezeNeverBlocksTheGrade() {
    when(calibrated.freezeOnFirstGradedAttempt(any(), any(), any(), any())).thenThrow(new IllegalStateException("db"));

    CalibrationFreeze.of(calibrated).onFirstGradedAttempt(attempt(challenge), new Choice(UUID.randomUUID(), run, false));

    verify(calibrated).freezeOnFirstGradedAttempt(course, challenge, attempt, run);
  }
}

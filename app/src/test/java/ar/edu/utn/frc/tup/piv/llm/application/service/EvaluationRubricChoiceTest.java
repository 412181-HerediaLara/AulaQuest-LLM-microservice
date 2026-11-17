package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort.GoverningCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La elección de rúbrica expone la corrida que rigió, para congelarla. */
class EvaluationRubricChoiceTest {
  private static final UUID INSTITUTIONAL = UUID.randomUUID();
  private static final UUID VERSION = UUID.randomUUID();
  private static final UUID RUN = UUID.randomUUID();

  private final CalibratedRubricPort calibrated = mock(CalibratedRubricPort.class);
  private final EvaluationRubricChoice choice = new EvaluationRubricChoice();
  private final ClosedAttempt attempt = new ClosedAttempt(UUID.randomUUID(), UUID.randomUUID(),
      UUID.randomUUID(), UUID.randomUUID(), new ObjectMapper().createArrayNode());

  @Test
  void aCalibrationCarriesTheRunThatGovernedTheChoice() {
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.of(new GoverningCalibration(VERSION, RUN, true)));

    var chosen = choice.choose(attempt, calibrated, INSTITUTIONAL);

    assertThat(chosen.version()).isEqualTo(VERSION);
    assertThat(chosen.runId()).isEqualTo(RUN);
    assertThat(chosen.calibrated()).isTrue();
    assertThat(choice.usesTeacherPrompt(chosen)).isTrue();
  }

  @Test
  void aRunCalibratedWithoutTheTeacherPromptDoesNotUseIt() {
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.of(new GoverningCalibration(VERSION, RUN, false)));

    assertThat(choice.usesTeacherPrompt(choice.choose(attempt, calibrated, INSTITUTIONAL))).isFalse();
  }

  @Test
  void withoutACalibrationTheInstitutionalRubricHasNoRunAndNoTeacherPrompt() {
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.empty());

    var chosen = choice.choose(attempt, calibrated, INSTITUTIONAL);

    assertThat(chosen.version()).isEqualTo(INSTITUTIONAL);
    assertThat(chosen.runId()).isNull();
    assertThat(chosen.calibrated()).isFalse();
    assertThat(choice.usesTeacherPrompt(chosen)).isFalse();
    assertThat(choice.teacherPrompt(chosen, mock(EvaluatorTeacherPrompt.class))).isEmpty();
  }
}

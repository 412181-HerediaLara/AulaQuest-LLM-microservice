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

  private static final java.time.Duration TIMEOUT = java.time.Duration.ofSeconds(90);
  private static final ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile DEFAULT =
      new ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile("none", 4096, TIMEOUT, true, 0L,
          ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.defaults());

  @Test
  void aCalibratedRunEvaluatesWithTheProfileItWasCertifiedWith() {
    var certified = new ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile("low", 2048, TIMEOUT, false, 9L,
        new ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule(3, 4, 5, 6, 7));
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.of(new GoverningCalibration(VERSION, RUN, true, certified)));

    var chosen = choice.choose(attempt, calibrated, INSTITUTIONAL);

    assertThat(choice.profileOf(chosen, DEFAULT, TIMEOUT)).isEqualTo(certified);
  }

  @Test
  void aRunFromBeforeTheProfileEvaluatesWithTheLegacyProfile() {
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.of(new GoverningCalibration(VERSION, RUN, true)));

    var profile = choice.profileOf(choice.choose(attempt, calibrated, INSTITUTIONAL), DEFAULT, TIMEOUT);

    assertThat(profile.rule()).isEqualTo(
        ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.fixed(5, 15));
    assertThat(profile.reasoningEffort()).isNull();
    assertThat(profile.maxOutputTokens()).isEqualTo(4096);
    assertThat(profile.callTimeout()).isEqualTo(TIMEOUT);
  }

  @Test
  void withoutACalibrationTheProfileIsTheDefaultOfTheConfiguration() {
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.empty());

    assertThat(choice.profileOf(choice.choose(attempt, calibrated, INSTITUTIONAL), DEFAULT, TIMEOUT))
        .isSameAs(DEFAULT);
  }
}

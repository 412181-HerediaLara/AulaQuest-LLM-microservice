package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OpenAnswerCoveragePropertiesTest {

  @Test
  void theNegationAndTheWeightsRunOnlyWhenTurnedOn() {
    assertThat(new OpenAnswerCoverageProperties(null, null).negates()).isFalse();
    assertThat(new OpenAnswerCoverageProperties(null, null).weighs()).isFalse();
    assertThat(new OpenAnswerCoverageProperties(false, false).negates()).isFalse();
    assertThat(new OpenAnswerCoverageProperties(true, false).negates()).isTrue();
    assertThat(new OpenAnswerCoverageProperties(false, true).weighs()).isTrue();
  }
}

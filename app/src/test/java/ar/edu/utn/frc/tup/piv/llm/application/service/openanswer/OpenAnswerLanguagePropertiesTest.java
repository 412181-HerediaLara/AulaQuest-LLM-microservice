package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OpenAnswerLanguagePropertiesTest {

  @Test
  void theLanguageIsDetectedOnlyWhenTurnedOn() {
    assertThat(new OpenAnswerLanguageProperties(null).detects()).isFalse();
    assertThat(new OpenAnswerLanguageProperties(false).detects()).isFalse();
    assertThat(new OpenAnswerLanguageProperties(true).detects()).isTrue();
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AssistanceModelFunctionTest {
  @Test
  void theSocraticLevelRunsOnTheTutorAndTheCodeLevelsOnTheCodeAgent() {
    assertThat(Assistance.SOCRATIC_TUTOR.modelFunction()).isEqualTo(ModelFunction.TUTOR);
    assertThat(Assistance.ASSISTED.modelFunction()).isEqualTo(ModelFunction.CODE_AGENT);
    assertThat(Assistance.AGENT.modelFunction()).isEqualTo(ModelFunction.CODE_AGENT);
  }
}

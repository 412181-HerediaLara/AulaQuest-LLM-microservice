package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** CODE_AGENT runs with the Tutor execution profile but is a separate function. */
class ModelFunctionProfileTest {
  @Test
  void onlyTheTutorAndTheCodeAgentUseTheTutorProfile() {
    assertThat(Arrays.stream(ModelFunction.values()).filter(ModelFunction::tutorProfile))
        .containsExactly(ModelFunction.TUTOR, ModelFunction.CODE_AGENT);
  }

  @Test
  void theCodeAgentHasTwoBackupsItsOwnBreakerAndIsAssignableGloballyAndPerCourse() {
    var function = ModelFunction.CODE_AGENT;

    assertThat(function.supportsBackups()).isTrue();
    assertThat(function.maxBackups()).isEqualTo(2);
    assertThat(function.ownBreaker()).isTrue();
    assertThat(function.assignable()).isTrue();
    assertThat(function.courseAssignable()).isTrue();
  }

  @Test
  void theCodeAgentIsAppendedAfterTheCourseAgent() {
    var values = ModelFunction.values();

    // CALIBRATION_COPILOT se agregó al final, después de CODE_AGENT: el orden relativo de AGENT y CODE_AGENT no cambia.
    assertThat(values[values.length - 1]).isEqualTo(ModelFunction.CALIBRATION_COPILOT);
    assertThat(values[values.length - 2]).isEqualTo(ModelFunction.CODE_AGENT);
    assertThat(values[values.length - 3]).isEqualTo(ModelFunction.AGENT);
  }

  @Test
  void theTutorKeepsItsSharedBreakerAndTheCourseAgentKeepsNoBackups() {
    assertThat(ModelFunction.TUTOR.ownBreaker()).isFalse();
    assertThat(ModelFunction.AGENT.tutorProfile()).isFalse();
    assertThat(ModelFunction.AGENT.supportsBackups()).isFalse();
  }
}

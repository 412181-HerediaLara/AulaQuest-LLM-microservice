package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CalibrationLifecycleStateMachineTest {
  private final CalibrationActivationStateMachine activation = CalibrationActivationStateMachine.standard();
  private final CalibrationVerificationStateMachine verification = CalibrationVerificationStateMachine.standard();

  @Test
  void activationAllowsOnlyDeclaredForwardTransitions() {
    assertThat(activation.allows("ACTIVE", "SUPERSEDED")).isTrue();
    assertThat(activation.allows("ACTIVE", "SUSPENDED_SECURITY")).isTrue();
    assertThat(activation.allows("SUPERSEDED", "ACTIVE")).isFalse();
    assertThat(activation.allows(null, "ACTIVE")).isFalse();
  }

  @Test
  void verificationRequiresQueuedThenRunningAndTerminalResult() {
    assertThat(verification.allows("QUEUED", "RUNNING")).isTrue();
    assertThat(verification.allows("RUNNING", "PASSED")).isTrue();
    assertThat(verification.allows("PASSED", "RUNNING")).isFalse();
    assertThat(verification.allows("RUNNING", "UNKNOWN")).isFalse();
  }
}

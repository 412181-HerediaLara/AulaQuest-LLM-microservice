package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class SkillStateMachineTest {
  @Test
  void acceptsEveryDeclaredValidTransition() {
    List<SkillState[]> valid = List.of(
        pair(SkillState.AVAILABLE, SkillState.UNDER_REVIEW),
        pair(SkillState.AVAILABLE, SkillState.ARCHIVED),
        pair(SkillState.AVAILABLE, SkillState.SUSPENDED),
        pair(SkillState.AVAILABLE, SkillState.DISABLED),
        pair(SkillState.AVAILABLE, SkillState.SECURITY_FAILED),
        pair(SkillState.UNDER_REVIEW, SkillState.AVAILABLE),
        pair(SkillState.UNDER_REVIEW, SkillState.SUSPENDED),
        pair(SkillState.UNDER_REVIEW, SkillState.DISABLED),
        pair(SkillState.UNDER_REVIEW, SkillState.SECURITY_FAILED),
        pair(SkillState.SUSPENDED, SkillState.AVAILABLE),
        pair(SkillState.SUSPENDED, SkillState.DISABLED),
        pair(SkillState.SUSPENDED, SkillState.SECURITY_FAILED));

    for (SkillState[] transition : valid) {
      assertThat(SkillStateMachine.transition(transition[0], transition[1]))
          .isEqualTo(transition[1]);
      assertThat(SkillStateMachine.canTransition(transition[0], transition[1])).isTrue();
    }
  }

  @Test
  void rejectsEveryTerminalOrUnsupportedTransitionWithoutMutation() {
    for (SkillState current : SkillState.values()) {
      for (SkillState target : SkillState.values()) {
        if (!SkillStateMachine.canTransition(current, target)) {
          assertThatThrownBy(() -> SkillStateMachine.transition(current, target))
              .isInstanceOf(SkillStateMachine.SkillInvalidTransition.class);
        }
      }
    }
  }

  @Test
  void exposesUseAttachmentAndReplacementRules() {
    assertThat(SkillStateMachine.canUse(SkillState.AVAILABLE)).isTrue();
    assertThat(SkillStateMachine.canAttach(SkillState.AVAILABLE)).isTrue();
    assertThat(SkillStateMachine.canReplace(SkillState.DISABLED)).isTrue();
    assertThat(SkillStateMachine.canReplace(SkillState.SECURITY_FAILED)).isTrue();
    assertThat(SkillStateMachine.canUse(SkillState.SUSPENDED)).isFalse();
    assertThat(SkillStateMachine.canAttach(SkillState.ARCHIVED)).isFalse();
  }

  private static SkillState[] pair(SkillState current, SkillState target) {
    return new SkillState[] {current, target};
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion.Skill;
import java.util.List;
import org.junit.jupiter.api.Test;

class EvaluatorSkillSetVersionTest {

  private static final Skill QUALITY = new Skill("code_quality", "Revisa nombres y duplicación.");
  private static final Skill TESTS = new Skill("test_runner", "Verifica casos límite.");

  @Test
  void theSameSetHasTheSameVersionInAnyOrder() {
    var first = EvaluatorSkillSetVersion.of(List.of(QUALITY, TESTS));
    var second = EvaluatorSkillSetVersion.of(List.of(TESTS, QUALITY));

    assertThat(first).isEqualTo(second);
    assertThat(first.hash()).hasSize(64).matches("[0-9a-f]+");
  }

  @Test
  void changingTheInstructionOfASkillChangesTheVersion() {
    var before = EvaluatorSkillSetVersion.of(List.of(QUALITY, TESTS));
    var after =
        EvaluatorSkillSetVersion.of(
            List.of(new Skill("code_quality", "Otra instrucción."), TESTS));

    assertThat(after).isNotEqualTo(before);
  }

  @Test
  void addingOrRemovingASkillChangesTheVersion() {
    var both = EvaluatorSkillSetVersion.of(List.of(QUALITY, TESTS));
    var one = EvaluatorSkillSetVersion.of(List.of(QUALITY));
    var none = EvaluatorSkillSetVersion.of(List.of());

    assertThat(List.of(both, one, none)).doesNotHaveDuplicates();
  }

  @Test
  void aKeyAndAnInstructionCannotBeShiftedToGetTheSameVersion() {
    var left = EvaluatorSkillSetVersion.of(List.of(new Skill("ab", "c")));
    var right = EvaluatorSkillSetVersion.of(List.of(new Skill("a", "bc")));

    assertThat(left).isNotEqualTo(right);
  }

  @Test
  void aMissingInstructionCountsAsEmpty() {
    var missing = EvaluatorSkillSetVersion.of(List.of(new Skill("code_quality", null)));
    var empty = EvaluatorSkillSetVersion.of(List.of(new Skill("code_quality", "")));

    assertThat(missing).isEqualTo(empty);
  }
}

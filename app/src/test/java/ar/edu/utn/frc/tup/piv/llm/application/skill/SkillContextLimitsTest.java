package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection.Entry;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Topes de contexto de las skills: una skill que no entra se rechaza con su nombre y el tope. */
class SkillContextLimitsTest {

  @Test
  void aSkillAtTheLimitEntersAndOneCharacterOverIsRejectedWithItsName() {
    SkillContextLimits limits = new SkillContextLimits(10, 100_000);

    limits.requireSkillFits("Revisor", "x".repeat(10));

    assertThatThrownBy(() -> limits.requireSkillFits("Revisor", "x".repeat(11)))
        .isInstanceOf(SkillContextLimitException.class)
        .hasMessage("La skill Revisor tiene 11 caracteres; el máximo es 10");
  }

  @Test
  void theCountIsOnTheNormalizedMarkdownSoLineEndingsDoNotInflateIt() {
    SkillContextLimits limits = new SkillContextLimits(3, 100_000);

    limits.requireSkillFits("Revisor", "abc\r\n\r\n");

    assertThat(SkillPromptSection.skillChars("abc\r\n\r\n")).isEqualTo(3);
  }

  @Test
  void theSectionTotalRejectsTheSkillThatWouldNotFitAndNamesTheLimit() {
    List<Entry> one = List.of(new Entry("A", "x".repeat(10)));
    int total = SkillPromptSection.sectionChars(one);
    SkillContextLimits limits = new SkillContextLimits(4000, total);

    limits.requireSectionFits(one);

    List<Entry> two = List.of(new Entry("A", "x".repeat(10)), new Entry("B", "x".repeat(10)));
    assertThatThrownBy(() -> limits.requireSectionFits(two))
        .isInstanceOf(SkillContextLimitException.class)
        .hasMessageStartingWith("Las skills del curso ocupan ")
        .hasMessageEndingWith("el máximo es " + total);
  }
}

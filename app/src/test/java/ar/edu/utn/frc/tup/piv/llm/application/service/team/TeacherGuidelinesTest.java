package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeacherGuidelines.Guideline;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TeacherGuidelinesTest {
  private static final String PROFILE = "{\"scope\":\"COURSE\",\"profile\":{\"skills\":["
      + "{\"skillKey\":\"pautas\",\"contentMarkdown\":\"# Pautas del docente\\n\\nD1. Contar qué hace.\\n"
      + "D2. Describir el problema.\\n- **D3.** Plan.\"},"
      + "{\"skillKey\":\"otra\",\"contentMarkdown\":\"Texto libre sin numerar.\"}]}}";

  @Test
  void extractsTheNumberedGuidelinesAndDropsTheirJsonCopyFromTheProfile() {
    var extracted = TeacherGuidelines.from(PROFILE);

    assertThat(extracted.guidelines()).containsExactly(new Guideline("D1", "Contar qué hace."),
        new Guideline("D2", "Describir el problema."), new Guideline("D3", "Plan."));
    assertThat(extracted.profile()).contains(TeacherGuidelines.MOVED).contains("Texto libre sin numerar.")
        .doesNotContain("Contar qué hace");
  }

  @Test
  void aSkillWithOtherTextKeepsItInTheProfileAndUnreadableProfilesAreLeftAlone() {
    String mixed = "{\"profile\":{\"skills\":[{\"contentMarkdown\":\"D1. Una.\\nAdemás hay texto.\"}]}}";
    assertThat(TeacherGuidelines.from(mixed).profile()).isEqualTo(mixed);
    assertThat(TeacherGuidelines.from(mixed).guidelines()).hasSize(1);
    assertThat(TeacherGuidelines.from("no es json").guidelines()).isEmpty();
    assertThat(TeacherGuidelines.from("no es json").profile()).isEqualTo("no es json");
    assertThat(TeacherGuidelines.from(null).profile()).isNull();
    assertThat(TeacherGuidelines.from("{\"profile\":{}}").guidelines()).isEmpty();
    assertThat(TeacherGuidelines.from("[1]").guidelines()).isEmpty();
  }

  @Test
  void theSectionHasOneRulePerLineWithItsIdAndTheApprovedRulesAfterThem() {
    UUID id = UUID.randomUUID();
    String section = TeacherGuidelines.section(TeacherGuidelines.from(PROFILE).guidelines(),
        List.of(new FrozenRule(id, "Problema", "Vale el contexto breve.")));

    assertThat(section).contains("PAUTAS DEL DOCENTE (mandan sobre el criterio por defecto")
        .contains("- [D1] Contar qué hace.\n").contains("- [D2] Describir el problema.\n")
        .contains("- [docente:" + id + "] (problema) Vale el contexto breve.");
    assertThat(section.indexOf("[D3]")).isLessThan(section.indexOf("[docente:"));
  }

  @Test
  void withoutGuidelinesTheSectionIsTheOldApprovedRulesOne() {
    UUID id = UUID.randomUUID();
    var frozen = List.of(new FrozenRule(id, null, "Criterio."));
    assertThat(TeacherGuidelines.section(List.of(), frozen)).isEqualTo(TeacherRulesSection.of(frozen));
    assertThat(TeacherGuidelines.section(List.of(), null)).isEmpty();
    assertThat(TeacherGuidelines.section(List.of(new Guideline("D1", "x")), null)).contains("[D1] x");
  }

  @Test
  void theArbiterGetsTheGuidelinesAsCitableRulesForEveryDimension() {
    var rules = TeacherGuidelines.arbiterRules(TeacherGuidelines.from(PROFILE).guidelines());

    assertThat(rules).extracting("id").containsExactly("D1", "D2", "D3");
    assertThat(rules).allMatch(rule -> rule.appliesTo("cualquiera"));
  }

  @Test
  void theArbiterIsToldToDecideByAGuidelineWhenItApplies() {
    assertThat(ArbiterPrompt.systemPrompt()).contains("Si una pauta del docente")
        .contains("decidí por ella y citala en rule").contains("mandan sobre el criterio por defecto");
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TeacherRulesSectionTest {
  private static final UUID ID = UUID.randomUUID();

  @Test
  void noRulesNoSection() {
    assertThat(TeacherRulesSection.of(List.of())).isEmpty();
    assertThat(TeacherRulesSection.of(null)).isEmpty();
    assertThat(TeacherRulesSection.arbiterRules(null)).isEmpty();
  }

  @Test
  void eachRuleCarriesItsCitableIdAndItsDimensionAndIsDelimitedAsTeacherData() {
    String section = TeacherRulesSection.of(List.of(
        new FrozenRule(ID, "Design", "Vale el   nivel alto\ncon un caso."),
        new FrozenRule(UUID.randomUUID(), null, "Sin dimensión.")));

    assertThat(section).contains("REGLAS DEL DOCENTE").contains("[docente:" + ID + "] (design) Vale el nivel alto")
        .contains("Sin dimensión.").contains("prompt_docente");
    assertThat(section.lines().filter(line -> line.startsWith("- ["))).hasSize(2);
  }

  @Test
  void theArbiterGetsTheSameRulesWithTheSameIdsAndTheirDimension() {
    var rules = TeacherRulesSection.arbiterRules(List.of(new FrozenRule(ID, "design", "Criterio."),
        new FrozenRule(UUID.randomUUID(), "  ", "Para todas.")));

    assertThat(rules.get(0).id()).isEqualTo("docente:" + ID);
    assertThat(rules.get(0).appliesTo("design")).isTrue();
    assertThat(rules.get(0).appliesTo("tests")).isFalse();
    assertThat(rules.get(1).appliesTo("tests")).isTrue();
  }
}

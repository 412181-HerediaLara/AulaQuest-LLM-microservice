package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class CitableRuleIdsTest {
  @Test
  void includesTheIdsOfTheRulesAndTheNumberedGuidelinesInsideTheirTexts() {
    var rules = List.of(
        new ArbiterRule("P1", null, "**P1. De quién es lo que se dice.** Solo se acredita al alumno."),
        new ArbiterRule("skill-1", null, "Skill pautas:\n# Pautas del docente\n\nD1. Contar qué hace.\nD12. Otra.\n"
            + "- D3. Con viñeta.\nNota D9. no va al inicio\nTexto Z. nada"),
        new ArbiterRule("docente:7", "problema", "criterio sin numerar"));

    assertThat(CitableRuleIds.of(rules)).containsExactlyInAnyOrder("P1", "skill-1", "D1", "D12", "D3", "docente:7");
    assertThat(CitableRuleIds.of(List.of())).isEmpty();
  }

  @Test
  void findsTheGuidelinesOfTheCompiledProfileWhereTheLineBreaksTravelEscaped() {
    String profile = "{\"skills\":[{\"contentMarkdown\":\"# Pautas del docente\\n\\nD1. Contar qué hace.\\nD2. Describir."
        + "\\nD3. Plan.\"}]}";

    assertThat(CitableRuleIds.of(List.of(), profile)).containsExactlyInAnyOrder("D1", "D2", "D3");
    assertThat(CitableRuleIds.of(List.of(), null)).isEmpty();
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** El prompt por defecto de los casos lleva la rúbrica publicada cargada. */
class GoldenCasesPromptBuilderTest {

  static DimensionCustomInput dimension(String key, String label, String text, int weight) {
    return new DimensionCustomInput(key, label, "Criterio " + text,
        new Anchors(new Anchor("Bajo " + text, 20, "e"), new Anchor("Medio " + text, 55, "e"),
            new Anchor("Alto " + text, 90, "e")), BigDecimal.valueOf(weight));
  }

  @Test
  void thePromptCarriesEachDimensionWithItsWeightAndItsThreeLevels() {
    var prompt = GoldenCasesPromptBuilder.build(
        List.of(dimension("autonomia", "Autonomía", "a", 60), dimension("claridad", "Claridad", "c", 40)), 4);

    assertThat(prompt).contains("Autonomía (clave autonomia, peso 60 %)").contains("Claridad (clave claridad, peso 40 %)")
        .contains("Bajo (20): Bajo a").contains("Medio (55): Medio a").contains("Alto (90): Alto c")
        .contains("Armá 4 casos de prueba").doesNotContain("{{");
  }

  @Test
  void aRubricTooBigForThePromptKeepsOnlyItsDimensions() {
    List<DimensionCustomInput> big = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      big.add(dimension("d" + i, "Dimensión " + i, "x".repeat(900), 10));
    }

    var prompt = GoldenCasesPromptBuilder.build(big, 3);

    assertThat(prompt.length()).isLessThanOrEqualTo(UserPromptBuilder.MAX_PROMPT);
    assertThat(prompt).contains("Dimensión 9 (clave d9, peso 10 %)").doesNotContain("Bajo (");
  }

  @Test
  void aDimensionWithoutLevelsIsListedWithoutItsLevelsAndDoesNotBreakThePrompt() {
    DimensionCustomInput withoutLevels = new DimensionCustomInput("claridad", "Claridad", "Criterio c",
        Anchors.none(), BigDecimal.valueOf(40));

    var prompt = GoldenCasesPromptBuilder.build(
        List.of(dimension("autonomia", "Autonomía", "a", 60), withoutLevels), 3);

    assertThat(prompt).contains("Autonomía (clave autonomia, peso 60 %)").contains("Bajo (20): Bajo a")
        .contains("Claridad (clave claridad, peso 40 %)").contains("Criterio c")
        .doesNotContain("Bajo (null)").doesNotContain("Anchors[");
    assertThat(prompt.lines().filter(line -> line.contains("Claridad")).findFirst().orElseThrow())
        .doesNotContain("Bajo");
  }

  @Test
  void longTextsAreCutAndTheCaseCountIsChecked() {
    var prompt = GoldenCasesPromptBuilder.build(List.of(dimension("a", "A", "x".repeat(500), 100)), 3);

    assertThat(prompt).contains("…");
    assertThatThrownBy(() -> GoldenCasesPromptBuilder.build(List.of(dimension("a", "A", "x", 100)), 2))
        .isInstanceOf(IllegalArgumentException.class);
  }
}

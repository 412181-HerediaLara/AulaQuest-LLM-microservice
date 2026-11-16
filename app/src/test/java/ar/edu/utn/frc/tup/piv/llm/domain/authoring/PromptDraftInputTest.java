package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.RubricRejectedException;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** El pedido del docente se valida antes de llamar al modelo: uno inválido no gasta. */
class PromptDraftInputTest {
  private static final String PROMPT = "Evaluá la autonomía.";

  @Test
  void aValidRubricKeepsItsKeysInOrder() {
    assertThat(AuthoringFixtures.input().keys()).containsExactly("autonomia", "claridad");
  }

  @Test
  void weightsMustBePositiveAndTotalOneHundred() {
    assertThatThrownBy(() -> new PromptDraftInput(PROMPT, List.of(dimension("a", 0), dimension("b", 100))))
        .isInstanceOf(RubricRejectedException.class).hasMessageContaining("between 0 and 100");
    assertThatThrownBy(() -> new PromptDraftInput(PROMPT, List.of(dimension("a", 50), dimension("b", 40))))
        .hasMessageContaining("total 100");
    assertThatThrownBy(() -> new PromptDraftInput(PROMPT, List.of(dimension("a", 50), dimension("a", 50))))
        .hasMessageContaining("unique key");
  }

  @Test
  void thePromptAndTheDimensionCountAreBounded() {
    assertThatThrownBy(() -> new PromptDraftInput(" ", List.of(dimension("a", 100))))
        .hasMessageContaining("teacher_prompt is required");
    assertThatThrownBy(() -> new PromptDraftInput("x".repeat(4001), List.of(dimension("a", 100))))
        .hasMessageContaining("at most 4000");
    assertThatThrownBy(() -> new PromptDraftInput(PROMPT, List.of())).hasMessageContaining("between 1 and 10");
    assertThatThrownBy(() -> new PromptDraftInput(PROMPT, null)).hasMessageContaining("between 1 and 10");
    assertThatThrownBy(() -> new PromptDraftInput(PROMPT, Collections.nCopies(11, dimension("a", 10))))
        .hasMessageContaining("between 1 and 10");
  }

  @Test
  void eachDimensionNeedsAValidKeyAndTexts() {
    var anchors = dimension("a", 100).anchors();
    var weight = BigDecimal.TEN;
    assertThatThrownBy(() -> new RubricDimensionSpec("Mayus", "n", weight, "d", anchors)).hasMessageContaining("key");
    assertThatThrownBy(() -> new RubricDimensionSpec(null, "n", weight, "d", anchors)).hasMessageContaining("key");
    assertThatThrownBy(() -> new RubricDimensionSpec("a", null, weight, "d", anchors)).hasMessageContaining("name");
    assertThatThrownBy(() -> new RubricDimensionSpec("a", "n", weight, "", anchors)).hasMessageContaining("description");
    // Sin niveles: la dimensión es válida y guarda anclas nulas (solo bundles v2).
    assertThat(new RubricDimensionSpec("a", "n", weight, "d", null).anchors()).isNull();
  }

  @Test
  void anchorsNeedTheThreeLevelsAScoreInRangeAndShortTexts() {
    var anchor = new RubricAnchor("ok", 50, null);
    assertThatThrownBy(() -> new RubricAnchors(anchor, null, anchor)).hasMessageContaining("low, medium and high");
    assertThatThrownBy(() -> new RubricAnchor("ok", 101, null)).hasMessageContaining("between 0 and 100");
    assertThatThrownBy(() -> new RubricAnchor("ok", -1, null)).hasMessageContaining("between 0 and 100");
    assertThatThrownBy(() -> new RubricAnchor(null, 10, null)).hasMessageContaining("behavior");
    assertThatThrownBy(() -> new RubricAnchor("ok", 10, "x".repeat(1001))).hasMessageContaining("example");
  }

  @Test
  void theModelOutputIsCheckedAndNeverRepaired() {
    assertThatThrownBy(() -> new DraftWarning("RARO", "m")).isInstanceOf(InvalidAuthoringOutputException.class);
    assertThatThrownBy(() -> new DraftWarning(null, "m")).isInstanceOf(InvalidAuthoringOutputException.class);
    assertThatThrownBy(() -> new DraftWarning("OTHER", " ")).isInstanceOf(InvalidAuthoringOutputException.class);
    assertThatThrownBy(() -> new DraftWarning("OTHER", null)).isInstanceOf(InvalidAuthoringOutputException.class);
    assertThatThrownBy(() -> new DraftWarning("OTHER", "x".repeat(501)))
        .isInstanceOf(InvalidAuthoringOutputException.class);
    assertThatThrownBy(() -> new PromptDraftResult(null, List.of(), "v", "m"))
        .isInstanceOf(InvalidAuthoringOutputException.class);
    assertThatThrownBy(() -> new PromptDraftResult("x".repeat(12_001), List.of(), "v", "m"))
        .isInstanceOf(InvalidAuthoringOutputException.class);
    assertThatThrownBy(() -> new PromptDraftResult("ok", Collections.nCopies(21, new DraftWarning("OTHER", "m")),
        "v", "m")).isInstanceOf(InvalidAuthoringOutputException.class);
    assertThat(new PromptDraftResult("ok", null, "v", "m").warnings()).isEmpty();
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Reglas de una rúbrica predefinida. */
class PredefinedRubricTest {

  @Test
  void aValidRubricKeepsItsValues() {
    var rubric = rubric("concept-explanation", 2, "Correcta si explica el concepto.");

    assertThat(rubric.id()).isEqualTo("concept-explanation");
    assertThat(rubric.version()).isEqualTo(2);
    assertThat(rubric.gradingInstructions()).isEqualTo("Correcta si explica el concepto.");
    assertThat(rubric.isDefault()).isFalse();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"Concept", "concepto explicado", "concept_explanation", "-concept",
      "concept-", "concept--explanation", "concepto-explicación"})
  void anIdOutsideTheKebabCaseFormatIsRejected(String id) {
    assertThatThrownBy(() -> rubric(id, 1, "Texto."))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void anIdLongerThanRubricRefAcceptsIsRejected() {
    assertThat(rubric("a".repeat(PredefinedRubric.ID_MAX_CHARS), 1, "Texto.").id())
        .hasSize(PredefinedRubric.ID_MAX_CHARS);
    assertThatThrownBy(() -> rubric("a".repeat(PredefinedRubric.ID_MAX_CHARS + 1), 1, "Texto."))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  void theVersionStartsAtOne(int version) {
    assertThatThrownBy(() -> rubric("comparison", version, "Texto."))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("comparison");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = "   ")
  void everyTextIsRequired(String blank) {
    assertThatThrownBy(() -> new PredefinedRubric("comparison", 1, blank, "Cuándo.", "Texto.", false))
        .hasMessageContaining("title");
    assertThatThrownBy(() -> new PredefinedRubric("comparison", 1, "Título", blank, "Texto.", false))
        .hasMessageContaining("description");
    assertThatThrownBy(() -> rubric("comparison", 1, blank))
        .hasMessageContaining("gradingInstructions");
  }

  @Test
  void theTextFitsInGradingInstructions() {
    String longest = "x".repeat(PredefinedRubric.INSTRUCTIONS_MAX_CHARS);
    assertThat(rubric("comparison", 1, longest).gradingInstructions()).isEqualTo(longest);
    assertThatThrownBy(() -> rubric("comparison", 1, longest + "x"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(String.valueOf(PredefinedRubric.INSTRUCTIONS_MAX_CHARS));
  }

  private static PredefinedRubric rubric(String id, int version, String text) {
    return new PredefinedRubric(id, version, "Título", "Cuándo usarla.", text, false);
  }
}

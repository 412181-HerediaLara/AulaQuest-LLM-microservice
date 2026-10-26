package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Reglas de una rúbrica sugerida por el asistente (L5). */
class RubricSuggestionTest {

  @Test
  void aValidSuggestionKeepsItsValues() {
    var suggestion = new RubricSuggestion("Correcta si define X.", "Sumé el puntaje parcial.", "m", "v1");

    assertThat(suggestion.gradingInstructions()).isEqualTo("Correcta si define X.");
    assertThat(suggestion.rationale()).isEqualTo("Sumé el puntaje parcial.");
    assertThat(suggestion.model()).isEqualTo("m");
    assertThat(suggestion.promptVersion()).isEqualTo("v1");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = "  ")
  void bothTextsAreRequired(String blank) {
    assertThatThrownBy(() -> new RubricSuggestion(blank, "Por qué.", "m", "v1"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RubricSuggestion("Rúbrica.", blank, "m", "v1"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theRubricFitsInGradingInstructions() {
    String longest = "x".repeat(PredefinedRubric.INSTRUCTIONS_MAX_CHARS);
    assertThat(new RubricSuggestion(longest, "Por qué.", "m", "v1").gradingInstructions())
        .hasSize(PredefinedRubric.INSTRUCTIONS_MAX_CHARS);
    assertThatThrownBy(() -> new RubricSuggestion(longest + "x", "Por qué.", "m", "v1"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theRationaleHasAMaximum() {
    String longest = "x".repeat(RubricSuggestion.RATIONALE_MAX_CHARS);
    assertThat(new RubricSuggestion("Rúbrica.", longest, "m", "v1").rationale())
        .hasSize(RubricSuggestion.RATIONALE_MAX_CHARS);
    assertThatThrownBy(() -> new RubricSuggestion("Rúbrica.", longest + "x", "m", "v1"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void modelAndPromptVersionAreRequired() {
    assertThatThrownBy(() -> new RubricSuggestion("Rúbrica.", "Por qué.", null, "v1"))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new RubricSuggestion("Rúbrica.", "Por qué.", "m", null))
        .isInstanceOf(NullPointerException.class);
  }
}

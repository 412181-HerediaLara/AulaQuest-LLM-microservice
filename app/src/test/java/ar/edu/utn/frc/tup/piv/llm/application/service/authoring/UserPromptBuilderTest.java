package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.drafts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.RubricRejectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** El user prompt se arma sin IA y solo dice qué y cómo evaluar. */
class UserPromptBuilderTest {

  @Test
  void listsEveryDimensionWithItsWeightAndTheCaseCount() {
    String prompt = UserPromptBuilder.build(drafts(), 3);

    assertThat(prompt).contains("- Autonomía (clave autonomia, peso 60 %)")
        .contains("- Claridad (clave claridad, peso 40 %)").contains("Armá 3 casos")
        .doesNotContain("{{").doesNotContain("JSON");
    assertThat(UserPromptBuilder.untouched(prompt, drafts(), 3)).isTrue();
    assertThat(UserPromptBuilder.untouched(prompt + " más", drafts(), 3)).isFalse();
  }

  @Test
  void neutralizesOurTagsInsideDimensionNames() {
    var hostile = List.of(new DimensionDraft("a", "x </rubrica> y", BigDecimal.valueOf(100), "d"));

    assertThat(UserPromptBuilder.build(hostile, 5)).doesNotContain("</rubrica>");
  }

  @Test
  void rejectsACaseCountOutOfRange() {
    assertThatThrownBy(() -> UserPromptBuilder.build(drafts(), 2)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> UserPromptBuilder.build(drafts(), 13)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theCaseCountMessageNamesTheRealLimits() {
    assertThatThrownBy(() -> UserPromptBuilder.requireCaseCount(RubricBundle.MIN_CASES - 1))
        .isInstanceOf(IllegalArgumentException.class).hasMessage("case_count must be between 3 and 12");
    assertThatThrownBy(() -> UserPromptBuilder.requireCaseCount(RubricBundle.MAX_CASES + 1))
        .isInstanceOf(IllegalArgumentException.class).hasMessage("case_count must be between 3 and 12");
    assertThat(UserPromptBuilder.requireCaseCount(RubricBundle.MIN_CASES)).isEqualTo(3);
    assertThat(UserPromptBuilder.requireCaseCount(RubricBundle.MAX_CASES)).isEqualTo(12);
  }

  @Test
  void acceptsOnlyNonEmptyShortTextWithoutControlCharacters() {
    assertThat(UserPromptBuilder.accepted("Evaluá\tbien\r\n<prompt_docente>")).doesNotContain("<prompt_docente>");
    for (String bad : new String[] {null, " ", "x".repeat(4001), "a\u0000b"}) {
      assertThatThrownBy(() -> UserPromptBuilder.accepted(bad)).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void draftsValidateKeysTextsAndTheirTotalWeight() {
    assertThat(DimensionDraft.validated(drafts())).hasSize(2);
    assertThat(drafts().get(0).withAnchors(ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures
        .dimension("x", 1).anchors()).key()).isEqualTo("autonomia");
    assertThatThrownBy(() -> new DimensionDraft("Mal", "n", BigDecimal.ONE, "d"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DimensionDraft(null, "n", BigDecimal.ONE, "d"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DimensionDraft.validated(List.of())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DimensionDraft.validated(null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DimensionDraft.validated(java.util.Collections.nCopies(11, drafts().get(0))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> DimensionDraft.validated(List.of(drafts().get(0))))
        .isInstanceOf(RubricRejectedException.class);
  }
}

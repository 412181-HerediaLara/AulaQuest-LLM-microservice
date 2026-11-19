package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Ruta de foco: las tres formas admitidas y el rechazo de cualquier otra. */
class CopilotFocusTest {

  @Test
  void parsesProposalFocus() {
    String id = "ff3ecb17-f732-47a2-82d9-f9133726a04f";
    var focus = CopilotFocus.parse("proposal:" + id);
    assertThat(focus.kind()).isEqualTo(CopilotFocus.Kind.PROPOSAL);
    assertThat(focus.key()).isEqualTo(id);
    assertThatThrownBy(() -> CopilotFocus.parse("proposal:bad"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesDimensionFields() {
    var focus = CopilotFocus.parse("dimensions[claridad].description");

    assertThat(focus.kind()).isEqualTo(CopilotFocus.Kind.DIMENSION_FIELD);
    assertThat(focus.key()).isEqualTo("claridad");
    assertThat(focus.field()).isEqualTo("description");
  }

  @Test
  void parsesCaseAndPrompt() {
    assertThat(CopilotFocus.parse("golden_cases[2]")).isEqualTo(new CopilotFocus(CopilotFocus.Kind.CASE, null, null, 2));
    assertThat(CopilotFocus.parse("teacher_prompt").kind()).isEqualTo(CopilotFocus.Kind.TEACHER_PROMPT);
  }

  @Test
  void rejectsMalformedPaths() {
    for (String path : new String[] {
        "dimensions[claridad].criterion", "dimensions[Clave].name", "dimensions[claridad]", "golden_cases[x]",
        "golden_cases[-1]", "skills", "", " teacher_prompt"}) {
      assertThatThrownBy(() -> CopilotFocus.parse(path)).as(path).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> CopilotFocus.parse(null)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesALevelField() {
    CopilotFocus focus = CopilotFocus.parse("dimensions[claridad].levels.medium");

    assertThat(focus.kind()).isEqualTo(CopilotFocus.Kind.DIMENSION_FIELD);
    assertThat(focus.key()).isEqualTo("claridad");
    assertThat(focus.field()).isEqualTo("levels.medium");
  }

  @Test
  void rejectsLevelPathsThatAreNotLowMediumOrHigh() {
    assertThatThrownBy(() -> CopilotFocus.parse("dimensions[claridad].levels.bajo"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CopilotFocus.parse("dimensions[claridad].levels"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}

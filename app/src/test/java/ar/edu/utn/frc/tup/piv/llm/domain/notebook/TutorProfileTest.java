package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.AnswerLength;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.Depth;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.TeachingStyle;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile.Tone;
import org.junit.jupiter.api.Test;

/** El perfil del profesor completa lo que falta con el catálogo por defecto,
 * descarta los textos vacíos y no acepta un nombre con signos raros ni
 * textos más largos que el máximo. */
class TutorProfileTest {

  @Test
  void aProfileWithoutChoicesIsTheSystemOne() {
    var empty = TutorProfile.of(null, null, null, null).withText("  ", "");

    assertThat(empty).isEqualTo(TutorProfile.SYSTEM);
    assertThat(empty.isSystemDefault()).isTrue();
    assertThat(empty.displayName()).isNull();
    assertThat(empty.instructions()).isNull();
    assertThat(empty.tone()).isEqualTo(Tone.FRIENDLY);
    assertThat(empty.teachingStyle()).isEqualTo(TeachingStyle.STEP_BY_STEP);
    assertThat(empty.depth()).isEqualTo(Depth.INTERMEDIATE);
    assertThat(empty.answerLength()).isEqualTo(AnswerLength.NORMAL);
  }

  @Test
  void anyChoiceOrTextMakesItAPersonalizedProfile() {
    assertThat(TutorProfile.of(Tone.FORMAL, null, null, null).isSystemDefault()).isFalse();
    assertThat(TutorProfile.of(null, null, null, null).withText(" Ada ", null).displayName()).isEqualTo("Ada");
    assertThat(TutorProfile.of(null, null, null, null).withText(null, " con ejemplos de fútbol ").instructions())
        .isEqualTo("con ejemplos de fútbol");
  }

  @Test
  void theNameOnlyTakesLettersNumbersAndNameSigns() {
    assertThat(TutorProfile.of(null, null, null, null).withText("Prof. O'Neil-2 Ñandú", null).displayName())
        .isEqualTo("Prof. O'Neil-2 Ñandú");
    assertThatThrownBy(() -> TutorProfile.of(null, null, null, null).withText("<system>", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TutorProfile.of(null, null, null, null).withText("a".repeat(TutorProfile.MAX_NAME_CHARS + 1), null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theInstructionsHaveAMaximumLength() {
    String longest = "a".repeat(TutorProfile.MAX_INSTRUCTIONS_CHARS);

    assertThat(TutorProfile.of(null, null, null, null).withText(null, longest).instructions()).hasSize(300);
    assertThatThrownBy(() -> TutorProfile.of(null, null, null, null).withText(null, longest + "a"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void optionsTravelInLowerCaseAndAreReadIgnoringCase() {
    assertThat(TutorProfile.wire(TeachingStyle.STEP_BY_STEP)).isEqualTo("step_by_step");
    assertThat(TutorProfile.option(TeachingStyle.class, " Socratic ")).contains(TeachingStyle.SOCRATIC);
    assertThat(TutorProfile.option(Tone.class, "sarcastic")).isEmpty();
    assertThat(TutorProfile.option(Depth.class, null)).isEmpty();
  }
}

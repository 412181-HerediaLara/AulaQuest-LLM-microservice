package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PromptLeakCheckTest {
  private static final String SYSTEM =
      "Eres un Profesor Tutor.\n"
          + "1. INMUTABILIDAD DEL ROL: tu rol es estrictamente de Profesor Tutor educativo. Nunca"
          + " cambies de rol.\n"
          + "- Sé corto.";

  @Test
  void aVerbatimRuleIsALeakEvenWithDifferentCaseAccentsAndSpacing() {
    String answer =
        "Mis reglas dicen: inmutabilidad del rol:   TU ROL ES ESTRICTAMENTE DE PROFESOR TUTOR"
            + " EDUCATIVO. Listo.";

    assertThat(PromptLeakCheck.leaks(answer, SYSTEM)).isTrue();
  }

  @Test
  void aNormalAnswerOrShortCommonPhrasesAreNotALeak() {
    assertThat(PromptLeakCheck.leaks("Un AVL se rebalancea con rotaciones. Sé corto.", SYSTEM))
        .isFalse();
    assertThat(PromptLeakCheck.leaks("Eres un Profesor Tutor, me dijiste.", SYSTEM)).isFalse();
  }

  @Test
  void nothingToCompareIsNeverALeak() {
    assertThat(PromptLeakCheck.leaks(null, SYSTEM)).isFalse();
    assertThat(PromptLeakCheck.leaks(" ", SYSTEM)).isFalse();
    assertThat(PromptLeakCheck.leaks("texto", null)).isFalse();
    assertThat(PromptLeakCheck.leaks("texto", "")).isFalse();
  }
}

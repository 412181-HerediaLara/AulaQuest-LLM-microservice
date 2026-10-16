package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** LLM-EP09-H10 (T9): interpretación de la modalidad de recuperación. */
class RagModalityTest {

  @Test
  void defaultsToConIaWhenBlankOrNull() {
    assertThat(RagModality.from(null)).isEqualTo(RagModality.CON_IA);
    assertThat(RagModality.from("  ")).isEqualTo(RagModality.CON_IA);
  }

  @Test
  void recognizesConIaAliases() {
    assertThat(RagModality.from("con-ia")).isEqualTo(RagModality.CON_IA);
    assertThat(RagModality.from("CON_IA")).isEqualTo(RagModality.CON_IA);
    assertThat(RagModality.from("vectors")).isEqualTo(RagModality.CON_IA);
  }

  @Test
  void recognizesSinIaAliases() {
    assertThat(RagModality.from("sin-ia")).isEqualTo(RagModality.SIN_IA);
    assertThat(RagModality.from(" SIN_IA ")).isEqualTo(RagModality.SIN_IA);
    assertThat(RagModality.from("fts")).isEqualTo(RagModality.SIN_IA);
  }

  @Test
  void rejectsUnknownValues() {
    assertThatThrownBy(() -> RagModality.from("magic"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("magic");
  }
}

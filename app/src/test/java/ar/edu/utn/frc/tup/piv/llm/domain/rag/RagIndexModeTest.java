package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RagIndexModeTest {

  @Test
  void blanksDefaultToBoth() {
    assertThat(RagIndexMode.from(null)).isEqualTo(RagIndexMode.BOTH);
    assertThat(RagIndexMode.from("   ")).isEqualTo(RagIndexMode.BOTH);
  }

  @Test
  void parsesValuesCaseInsensitively() {
    assertThat(RagIndexMode.from("VECTORS")).isEqualTo(RagIndexMode.VECTORS);
    assertThat(RagIndexMode.from("lexical")).isEqualTo(RagIndexMode.LEXICAL);
    assertThat(RagIndexMode.from("Both")).isEqualTo(RagIndexMode.BOTH);
    assertThat(RagIndexMode.from(" sin-ia ")).isEqualTo(RagIndexMode.LEXICAL);
  }

  @Test
  void rejectsUnknownValues() {
    assertThatThrownBy(() -> RagIndexMode.from("misterio"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void reportsWhichArtifactsAreIndexed() {
    assertThat(RagIndexMode.VECTORS.indexesVectors()).isTrue();
    assertThat(RagIndexMode.VECTORS.indexesLexical()).isFalse();
    assertThat(RagIndexMode.LEXICAL.indexesVectors()).isFalse();
    assertThat(RagIndexMode.LEXICAL.indexesLexical()).isTrue();
    assertThat(RagIndexMode.BOTH.indexesVectors()).isTrue();
    assertThat(RagIndexMode.BOTH.indexesLexical()).isTrue();
  }
}

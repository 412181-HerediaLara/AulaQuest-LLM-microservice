package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RagChunkingPropertiesTest {

  @Test
  void testDefaults() {
    RagChunkingProperties props = new RagChunkingProperties(null, null, null);
    assertThat(props.size()).isEqualTo(1000);
    assertThat(props.overlap()).isEqualTo(200);
    assertThat(props.minSize()).isEqualTo(100);
  }

  @Test
  void testExplicitValues() {
    RagChunkingProperties props = new RagChunkingProperties(500, 50, 20);
    assertThat(props.size()).isEqualTo(500);
    assertThat(props.overlap()).isEqualTo(50);
    assertThat(props.minSize()).isEqualTo(20);
  }

  @Test
  void rejectsANonPositiveSize() {
    assertThatThrownBy(() -> new RagChunkingProperties(0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("size");
  }

  @Test
  void rejectsANegativeOverlap() {
    assertThatThrownBy(() -> new RagChunkingProperties(500, -1, 20))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("overlap");
  }

  @Test
  void rejectsANegativeMinSize() {
    assertThatThrownBy(() -> new RagChunkingProperties(500, 50, -1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("minSize");
  }

  @Test
  void rejectsAnOverlapThatIsNotSmallerThanTheSize() {
    assertThatThrownBy(() -> new RagChunkingProperties(500, 500, 20))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("overlap");
  }
}

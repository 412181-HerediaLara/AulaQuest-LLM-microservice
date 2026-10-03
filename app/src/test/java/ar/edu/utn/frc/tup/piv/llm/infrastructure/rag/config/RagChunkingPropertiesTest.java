package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import static org.assertj.core.api.Assertions.assertThat;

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
}

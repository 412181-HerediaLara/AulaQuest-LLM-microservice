package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RagPageClassifierPropertiesTest {

  @Test
  void appliesDefaultsWhenNothingIsConfigured() {
    RagPageClassifierProperties props = new RagPageClassifierProperties(null, null);

    assertThat(props.textDensityThreshold()).isEqualTo(0.15);
    assertThat(props.imageAreaRatioThreshold()).isEqualTo(0.30);
  }

  @Test
  void keepsExplicitValues() {
    RagPageClassifierProperties props = new RagPageClassifierProperties(0.4, 0.6);

    assertThat(props.textDensityThreshold()).isEqualTo(0.4);
    assertThat(props.imageAreaRatioThreshold()).isEqualTo(0.6);
  }

  @Test
  void rejectsADensityThresholdOutsideTheUnitRange() {
    assertThatThrownBy(() -> new RagPageClassifierProperties(-0.5, 0.3))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("textDensityThreshold");
    assertThatThrownBy(() -> new RagPageClassifierProperties(1.5, 0.3))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("textDensityThreshold");
  }

  @Test
  void rejectsAnImageRatioThresholdOutsideTheUnitRange() {
    assertThatThrownBy(() -> new RagPageClassifierProperties(0.15, -0.1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatioThreshold");
    assertThatThrownBy(() -> new RagPageClassifierProperties(0.15, 2.0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatioThreshold");
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Tope de regeneraciones de la propuesta asistida: de 0 a 5. */
class GoldenSetProposalPropertiesTest {
  @Test
  void acceptsTheWholeRange() {
    assertThat(new GoldenSetProposalProperties(0).maxRegenerations()).isZero();
    assertThat(new GoldenSetProposalProperties(5).maxRegenerations()).isEqualTo(5);
  }

  @Test
  void rejectsValuesOutsideTheRange() {
    assertThatThrownBy(() -> new GoldenSetProposalProperties(-1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new GoldenSetProposalProperties(6)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void defaultsToTwoRegenerations() {
    assertThat(GoldenSetProposalProperties.defaults().maxRegenerations()).isEqualTo(2);
  }
}

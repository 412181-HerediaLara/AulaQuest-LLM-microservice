package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode;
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

  @Test
  void rehearsalRepetitionsDefaultToOneAndTheModeToExact() {
    var defaults = GoldenSetProposalProperties.defaults();

    assertThat(defaults.rehearsalRepetitions()).isEqualTo(1);
    assertThat(defaults.targetMode()).isEqualTo(TargetMode.EXACT);
    assertThat(new GoldenSetProposalProperties(3).rehearsalRepetitions()).isEqualTo(1);
    assertThat(new GoldenSetProposalProperties(2, 3, null).targetMode()).isEqualTo(TargetMode.EXACT);
  }

  @Test
  void rehearsalRepetitionsAcceptOneToFiveAndTheLevelsMode() {
    assertThat(new GoldenSetProposalProperties(2, 1, TargetMode.LEVELS).targetMode()).isEqualTo(TargetMode.LEVELS);
    assertThat(new GoldenSetProposalProperties(2, 5, TargetMode.EXACT).rehearsalRepetitions()).isEqualTo(5);
    assertThatThrownBy(() -> new GoldenSetProposalProperties(2, 0, TargetMode.EXACT))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rehearsal-repetitions");
    assertThatThrownBy(() -> new GoldenSetProposalProperties(2, 6, TargetMode.EXACT))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rehearsal-repetitions");
  }
}

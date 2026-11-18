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
  void rehearsalRepetitionsDefaultToThreeAndTheModeToLevels() {
    var defaults = GoldenSetProposalProperties.defaults();

    assertThat(defaults.rehearsalRepetitions()).isEqualTo(3);
    assertThat(defaults.targetMode()).isEqualTo(TargetMode.LEVELS);
    assertThat(new GoldenSetProposalProperties(2, 3, null).targetMode()).isEqualTo(TargetMode.LEVELS);
  }

  @Test
  void theSingleArgumentConstructorKeepsTheV5Behaviour() {
    var v5 = new GoldenSetProposalProperties(3);

    assertThat(v5.rehearsalRepetitions()).isEqualTo(1);
    assertThat(v5.targetMode()).isEqualTo(TargetMode.EXACT);
  }

  @Test
  void springBindsTheDefaultsOfApplicationYml() {
    var binder = new org.springframework.boot.context.properties.bind.Binder(
        new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(java.util.Map.of()));
    var bound = binder.bindOrCreate("llm.golden-set-proposal", GoldenSetProposalProperties.class);

    assertThat(bound.rehearsalRepetitions()).isEqualTo(3);
    assertThat(bound.targetMode()).isEqualTo(TargetMode.LEVELS);
    assertThat(bound.maxRegenerations()).isEqualTo(2);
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

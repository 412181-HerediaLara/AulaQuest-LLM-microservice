package ar.edu.utn.frc.tup.piv.llm.domain.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class HelpDomainEdgeTest {

  @Test
  void aNullHeadingIsNotABlockType() {
    assertThat(HelpBlockType.fromHeading(null)).isEmpty();
  }

  @Test
  void anUnknownHeadingIsNotABlockType() {
    assertThat(HelpBlockType.fromHeading("Introducción general")).isEmpty();
  }

  @Test
  void statusNamesAreNormalizedAndBlankOnesRejected() {
    assertThat(HelpManualStatus.fromName(" active ")).isEqualTo(HelpManualStatus.ACTIVE);
    assertThatThrownBy(() -> HelpManualStatus.fromName(null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> HelpManualStatus.fromName("  ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> HelpManualStatus.fromName("nope")).isInstanceOf(IllegalArgumentException.class);
  }
}

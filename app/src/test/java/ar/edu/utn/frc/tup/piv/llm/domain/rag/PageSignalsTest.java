package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PageSignalsTest {

  @Test
  void noneIsTheNeutralSignal() {
    assertThat(PageSignals.NONE.imageAreaRatio()).isZero();
    assertThat(PageSignals.NONE.hasTables()).isFalse();
    assertThat(PageSignals.NONE.hasDiagram()).isFalse();
  }

  @Test
  void rejectsAnImageRatioOutsideTheUnitRange() {
    assertThatThrownBy(() -> new PageSignals(-0.1, false, false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatio");
    assertThatThrownBy(() -> new PageSignals(1.1, false, false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatio");
  }

  @Test
  void rejectsNonNumericRatios() {
    assertThatThrownBy(() -> new PageSignals(Double.NaN, false, false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatio");
  }
}

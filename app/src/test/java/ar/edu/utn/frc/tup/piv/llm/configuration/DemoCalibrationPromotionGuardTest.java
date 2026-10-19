package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DemoCalibrationPromotionGuardTest {
  @Test
  void rejectsEnablingTheDemoSeedAndThePromotionTogether() {
    assertThatThrownBy(() -> new DemoCalibrationPromotionGuard(true))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no pueden estar encendidos a la vez");
  }

  @Test
  void allowsTheDemoSeedWithoutThePromotion() {
    assertThatCode(() -> new DemoCalibrationPromotionGuard(false)).doesNotThrowAnyException();
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class CalibrationEffectPropertiesTest {
  private static CalibrationEffectProperties bind(java.util.Map<String, String> values) {
    return new Binder(new MapConfigurationPropertySource(values))
        .bindOrCreate("llm.calibration.effect", CalibrationEffectProperties.class);
  }

  @Test
  void isOnByDefaultWithAHalfPointTolerance() {
    var defaults = CalibrationEffectProperties.defaults();
    assertThat(defaults.enabled()).isTrue();
    assertThat(defaults.tolerance()).isEqualByComparingTo("0.5");
    var bound = bind(java.util.Map.of());
    assertThat(bound.enabled()).isTrue();
    assertThat(bound.tolerance()).isEqualByComparingTo("0.5");
  }

  @Test
  void canBeSwitchedOffByTheProperty() {
    var bound = bind(java.util.Map.of("llm.calibration.effect.enabled", "false"));
    assertThat(bound.enabled()).isFalse();
    assertThat(bound.tolerance()).isEqualByComparingTo("0.5");
  }

  @Test
  void rejectsAToleranceOutOfRange() {
    assertThatThrownBy(() -> new CalibrationEffectProperties(true, BigDecimal.valueOf(-1)))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("llm.calibration.effect.tolerance");
    assertThatThrownBy(() -> new CalibrationEffectProperties(true, BigDecimal.valueOf(51)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CalibrationEffectProperties(true, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new CalibrationEffectProperties(false, BigDecimal.ZERO).enabled()).isFalse();
  }
}

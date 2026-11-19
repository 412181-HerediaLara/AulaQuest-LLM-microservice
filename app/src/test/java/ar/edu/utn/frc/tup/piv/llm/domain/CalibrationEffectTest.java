package ar.edu.utn.frc.tup.piv.llm.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CalibrationEffectTest {
  private static CalibrationEffect.Measurement measurement(String distance, String agreement) {
    return new CalibrationEffect.Measurement(new BigDecimal(distance),
        agreement == null ? null : new BigDecimal(agreement));
  }

  @Test
  void reportsDirectionAndKeepsLevelAgreement() {
    var with = measurement("3.0", "0.75");
    var without = measurement("5.0", "0.50");
    var effect = CalibrationEffect.compare(with, without);
    assertThat(effect.verdict()).isEqualTo(CalibrationEffect.Verdict.ACERCA);
    assertThat(effect.difference()).isEqualByComparingTo("-2");
    assertThat(effect.withPackage().levelAgreement()).isEqualByComparingTo("0.75");
    assertThat(CalibrationEffect.compare(without, with).verdict()).isEqualTo(CalibrationEffect.Verdict.ALEJA);
    assertThat(CalibrationEffect.compare(with, measurement("3.00", null)).verdict())
        .isEqualTo(CalibrationEffect.Verdict.SIN_EFECTO);
  }

  @Test
  void rejectsInvalidMeasurements() {
    assertThatThrownBy(() -> measurement("-1", "0.5")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> measurement("1", "1.1")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> measurement("1", "-0.1")).isInstanceOf(IllegalArgumentException.class);
  }
}

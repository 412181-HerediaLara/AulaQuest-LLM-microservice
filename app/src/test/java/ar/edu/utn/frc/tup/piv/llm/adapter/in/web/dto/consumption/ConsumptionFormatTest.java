package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ConsumptionFormatTest {

  @Test
  void moneyHasFourDecimalsAndIsRoundedOnceFromTheExactValue() {
    assertThat(ConsumptionFormat.usd(new BigDecimal("3.10000000"))).isEqualTo("3.1000");
    assertThat(ConsumptionFormat.usd(new BigDecimal("0.00012500"))).isEqualTo("0.0001");
    assertThat(ConsumptionFormat.usd(new BigDecimal("0.00015000"))).isEqualTo("0.0002");
    assertThat(ConsumptionFormat.usd(BigDecimal.ZERO)).isEqualTo("0.0000");
  }

  @Test
  void moneyNeverUsesScientificNotation() {
    assertThat(ConsumptionFormat.usd(new BigDecimal("0E-8"))).isEqualTo("0.0000");
    assertThat(ConsumptionFormat.usd(new BigDecimal("1E+3"))).isEqualTo("1000.0000");
  }

  @Test
  void theAverageIsDividedFromTheExactCostNotFromARoundedOne() {
    assertThat(ConsumptionFormat.averageUsd(new BigDecimal("3.10000000"), 301)).isEqualTo("0.0103");
    assertThat(ConsumptionFormat.averageUsd(new BigDecimal("1"), 3)).isEqualTo("0.3333");
    assertThat(ConsumptionFormat.averageUsd(new BigDecimal("5"), 0)).isEqualTo("0.0000");
  }

  @Test
  void aMoneyPercentageIsComputedFromExactAmountsAndNeverDividesByZero() {
    assertThat(ConsumptionFormat.percent(new BigDecimal("5.00000000"), new BigDecimal("20"))).isEqualTo("25.00");
    assertThat(ConsumptionFormat.percent(new BigDecimal("1"), new BigDecimal("3"))).isEqualTo("33.33");
    assertThat(ConsumptionFormat.percent(new BigDecimal("25"), new BigDecimal("20"))).isEqualTo("125.00");
    assertThat(ConsumptionFormat.percent(new BigDecimal("5"), BigDecimal.ZERO)).isEqualTo("0.00");
  }

  @Test
  void percentagesHaveTwoDecimals() {
    assertThat(ConsumptionFormat.percent(4, 301)).isEqualTo("1.33");
    assertThat(ConsumptionFormat.percent(1, 62)).isEqualTo("1.61");
    assertThat(ConsumptionFormat.percent(0, 25)).isEqualTo("0.00");
    assertThat(ConsumptionFormat.percent(5, 0)).isEqualTo("0.00");
    assertThat(ConsumptionFormat.percent(3, 3)).isEqualTo("100.00");
  }
}

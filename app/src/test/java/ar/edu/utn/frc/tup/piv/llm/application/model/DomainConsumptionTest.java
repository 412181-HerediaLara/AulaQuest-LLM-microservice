package ar.edu.utn.frc.tup.piv.llm.application.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class DomainConsumptionTest {

  @Test
  void averageCostPerCallIsExactAndRoundedToEightDecimals() {
    var totals = new ConsumptionTotals(3, 30, 9, new BigDecimal("1.00000000"));

    var domain = new DomainConsumption("tutor", totals, 0, 12.5);

    assertThat(domain.avgCostPerCallUsd()).isEqualByComparingTo("0.33333333");
    assertThat(domain.avgCostPerCallUsd().scale()).isEqualTo(8);
  }

  @Test
  void aDomainWithoutCallsHasZeroAverageCost() {
    var domain = new DomainConsumption("rag", new ConsumptionTotals(0, 0, 0, BigDecimal.ZERO), 0, 0);

    assertThat(domain.avgCostPerCallUsd()).isEqualByComparingTo(BigDecimal.ZERO);
  }
}

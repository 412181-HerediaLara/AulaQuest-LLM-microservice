package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumption;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserAmountsTest {
  private final UserConsumption item = new UserConsumption(UUID.randomUUID(), UUID.randomUUID(),
      new BigDecimal("2"), new BigDecimal("0.5"), 1, 10);

  @Test
  void aProfessorWithHistoricalAllocationKeepsTheZeroAllocationContractWithoutChangingTheLedger() {
    var amounts = UserAmounts.of(item, true);
    assertThat(amounts.allocatedUsd()).isEqualTo("0.0000");
    assertThat(amounts.remainingUsd()).isEqualTo("0.0000");
    assertThat(amounts.consumedUsd()).isEqualTo("0.5000");
    assertThat(item.allocatedUsd()).isEqualByComparingTo("2");
  }

  @Test
  void studentAmountsKeepTheirActualAllocationConsumptionAndRemaining() {
    var amounts = UserAmounts.of(item, false);
    assertThat(amounts.allocatedUsd()).isEqualTo("2.0000");
    assertThat(amounts.consumedUsd()).isEqualTo("0.5000");
    assertThat(amounts.remainingUsd()).isEqualTo("1.5000");
  }
}

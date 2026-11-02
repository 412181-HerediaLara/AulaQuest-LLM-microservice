package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ProtectedAllocationTest {
  @Test
  void floorCountsConsumptionReservationsAndFreePurchasedOnce() {
    // C + R + comprado libre: lo comprado reservado ya está dentro de R.
    assertThat(ProtectedAllocation.minimum(new BigDecimal("0.08"), new BigDecimal("0.03"), new BigDecimal("0.02")))
        .isEqualByComparingTo("0.13");
  }

  @Test
  void floorMayExceedTheAllocationWhenThereIsDebt() {
    BigDecimal minimum = ProtectedAllocation.minimum(new BigDecimal("0.12"), BigDecimal.ZERO, BigDecimal.ZERO);
    assertThat(minimum).isEqualByComparingTo("0.12");
    assertThat(ProtectedAllocation.maximumReduction(new BigDecimal("0.10"), minimum, BigDecimal.ONE)).isZero();
  }

  @ParameterizedTest
  @CsvSource({
      // asignado, piso, partidas gratuitas libres, reducción máxima
      "1.00,0.40,1.00,0.60",
      "1.00,0.40,0.25,0.25",
      "1.00,1.00,1.00,0",
      "0.50,0,0,0"})
  void reductionIsBoundedByTheFloorAndByMaterializableFreeLots(String allocated, String minimum, String free,
      String expected) {
    assertThat(ProtectedAllocation.maximumReduction(new BigDecimal(allocated), new BigDecimal(minimum),
        new BigDecimal(free))).isEqualByComparingTo(expected);
  }

  @Test
  void negativeOrOverPreciseAmountsAreRejected() {
    assertThatThrownBy(() -> ProtectedAllocation.minimum(new BigDecimal("-0.01"), BigDecimal.ZERO, BigDecimal.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ProtectedAllocation.maximumReduction(BigDecimal.ONE, BigDecimal.ZERO,
        new BigDecimal("-1"))).isInstanceOf(IllegalArgumentException.class);
  }
}

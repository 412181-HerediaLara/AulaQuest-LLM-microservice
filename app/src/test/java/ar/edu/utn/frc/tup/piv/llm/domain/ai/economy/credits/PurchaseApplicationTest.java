package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Business examples use USD; neither financial consumption nor reservations are posted again. */
class PurchaseApplicationTest {
  @org.junit.jupiter.api.Test
  void frozenAllocationCannotArtificiallyProtectCoverageOfUnallocatedConsumption() {
    var result = PurchaseApplication.byObligations(new BigDecimal("0.15"), new BigDecimal("0.08"), BigDecimal.ZERO,
        new BigDecimal("0.05"), new BigDecimal("0.03"), BigDecimal.ZERO);
    assertThat(result.allocatedUsd()).isEqualByComparingTo("0.20");
    assertThat(result.availableUsd()).isEqualByComparingTo("0.12");
    assertThat(result.priorConsumptionUsd()).isEqualByComparingTo("0.03");
    assertThat(result.protectedRemainingUsd()).isEqualByComparingTo("0.02");
  }
  @ParameterizedTest
  @CsvSource({
      "0.10,0.12,0,0.05,0.02,0,0.03,0.03",
      "0.10,0.17,0,0.05,0.05,0,0,-0.02",
      "0.10,0.15,0,0.05,0.05,0,0,0",
      "0.10,0.09,0.03,0.05,0,0.02,0.03,0.03",
      "0.10,0.12,0.03,0.04,0.02,0.02,0,-0.01",
      "0.10,0.01,0.01,0.05,0,0,0.05,0.13",
      "0,0,0,0.05,0,0,0.05,0.05",
      "0.10,0.10000001,0,0.0001,0.00000001,0,0.00009999,0.00009999"
  })
  void purchasesCoverAccruedObligationsExactly(String a, String c, String r, String q,
      String consumption, String reservation, String free, String available) {
    var result = PurchaseApplication.apply(money(a), money(c), money(r), money(q));
    assertThat(result.priorConsumptionUsd()).isEqualByComparingTo(consumption);
    assertThat(result.priorReservationsUsd()).isEqualByComparingTo(reservation);
    assertThat(result.freeUsd()).isEqualByComparingTo(free);
    assertThat(result.availableUsd()).isEqualByComparingTo(available);
    assertThat(result.allocatedUsd()).isEqualByComparingTo(money(a).add(money(q)));
    assertThat(result.protectedRemainingUsd()).isEqualByComparingTo(money(q).subtract(money(consumption)));
    assertThat(result.replacedCommitmentUsd()).isEqualByComparingTo(money(consumption).add(money(reservation)));
  }

  @Test
  void coveringDebtReleasesOnlyTheExistingExcessWithoutCreatingFunding() {
    var purchase = PurchaseApplication.apply(money("0.10"), money("0.12"), money("0"), money("0.05"));
    BigDecimal before = money("1").subtract(money("0.10")).subtract(money("0.02")).subtract(money("0.05"));
    BigDecimal after = money("1").subtract(purchase.allocatedUsd());
    assertThat(after.subtract(before)).isEqualByComparingTo(purchase.replacedCommitmentUsd());
    assertThat(ProtectedAllocation.minimum(money("0.12"), money("0"), purchase.freeUsd()))
        .isEqualByComparingTo("0.15");
  }

  @Test
  void reservedPurchaseRightsBecomeFreeOnlyWhenReservationIsReleased() {
    var purchase = PurchaseApplication.apply(money("0.10"), money("0.09"), money("0.03"), money("0.05"));
    assertThat(ProtectedAllocation.minimum(money("0.09"), money("0.03"), purchase.freeUsd()))
        .isEqualByComparingTo("0.15");
    assertThat(ProtectedAllocation.minimum(money("0.09"), money("0"), purchase.protectedRemainingUsd()))
        .isEqualByComparingTo("0.14");
    assertThat(ProtectedAllocation.maximumReduction(purchase.allocatedUsd(), money("0.14"), money("0.01")))
        .isEqualByComparingTo("0.01");
  }

  @Test
  void reductionNeedsBothFinancialRoomAndActualReducibleLots() {
    assertThat(ProtectedAllocation.maximumReduction(money("0.10"), money("0.12"), money("1"))).isZero();
    assertThat(ProtectedAllocation.maximumReduction(money("1"), money("0.5"), money("0.2")))
        .isEqualByComparingTo("0.2");
  }

  @Test
  void invalidInputsNeverCreateAnApplication() {
    for (String invalid : new String[] {"0", "-1", "0.000000001", "10000000000000000"}) {
      assertThatThrownBy(() -> PurchaseApplication.apply(money("0"), money("0"), money("0"), money(invalid)))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> PurchaseApplication.apply(null, money("0"), money("0"), money("1")))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new PurchaseApplication(money("1"), money("0"), money("0"), money("0"),
        money("1"), money("0"))).isInstanceOf(IllegalArgumentException.class);
  }

  private static BigDecimal money(String text) {
    return new BigDecimal(text);
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatNoException;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class CreditFactDeltaTest {
  @Test
  void negativeCanonicalAmountsAreInvalidEvidence() {
    assertThatThrownBy(() -> CreditFactDelta.requireCanonical(new BigDecimal("-0.01"), BigDecimal.ZERO))
        .isInstanceOf(EconomicFailure.class).hasMessage("INVALID_EVIDENCE");
    assertThatThrownBy(() -> CreditFactDelta.requireCanonical(BigDecimal.ZERO, new BigDecimal("-0.01")))
        .isInstanceOf(EconomicFailure.class).hasMessage("INVALID_EVIDENCE");
    assertThatNoException().isThrownBy(() -> CreditFactDelta.requireCanonical(BigDecimal.ZERO, BigDecimal.ONE));
  }

  @ParameterizedTest
  @CsvSource({"0.5,0.2,0.3", "0.2,0.5,-0.3", "0.4,0.4,0"})
  void consumptionFollowsTheCanonicalDifference(String canonical, String attributed, String expected) {
    assertThat(CreditFactDelta.consumption(new BigDecimal(canonical), new BigDecimal(attributed)))
        .isEqualByComparingTo(expected);
  }

  @ParameterizedTest
  @CsvSource({"1,0.4,0.6", "0.4,1,0", "0.4,0.4,0"})
  void onlyAShrinkingReservationIsReleased(String attributed, String canonical, String expected) {
    assertThat(CreditFactDelta.release(new BigDecimal(attributed), new BigDecimal(canonical)))
        .isEqualByComparingTo(expected);
  }

  @ParameterizedTest
  @CsvSource({"1,0.4,0.6", "0.4,1,0", "0.4,0.4,0"})
  void onlyAGrowingReservationNeedsAttribution(String canonical, String attributed, String expected) {
    assertThat(CreditFactDelta.missingReservation(new BigDecimal(canonical), new BigDecimal(attributed)))
        .isEqualByComparingTo(expected);
  }
}

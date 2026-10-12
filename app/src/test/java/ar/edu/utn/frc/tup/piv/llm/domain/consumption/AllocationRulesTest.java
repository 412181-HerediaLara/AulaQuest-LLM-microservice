package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class AllocationRulesTest {

  private static BigDecimal usd(String value) {
    return new BigDecimal(value);
  }

  @Test
  void anAmountEqualToOrAboveWhatWasConsumedIsAccepted() {
    assertThatCode(() -> AllocationRules.requireNotBelowConsumed(usd("0.45"), usd("0.45")))
        .doesNotThrowAnyException();
    assertThatCode(() -> AllocationRules.requireNotBelowConsumed(usd("2"), usd("0.45")))
        .doesNotThrowAnyException();
  }

  @Test
  void anAmountBelowWhatWasConsumedCarriesTheMinimum() {
    assertThatThrownBy(() -> AllocationRules.requireNotBelowConsumed(usd("0.10"), usd("0.90")))
        .isInstanceOfSatisfying(
            AmountBelowMinimumException.class,
            exception -> assertThat(exception.minimumUsd()).isEqualByComparingTo("0.90"));
  }

  @Test
  void theSumMayReachTheTotalButNotPassIt() {
    assertThatCode(() -> AllocationRules.requireRoom(usd("10"), usd("9.9"), usd("0.1")))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> AllocationRules.requireRoom(usd("10"), usd("9.9"), usd("0.11")))
        .isInstanceOfSatisfying(
            BudgetExceededException.class,
            exception -> assertThat(exception.availableUsd()).isEqualByComparingTo("0.1"));
  }

  @Test
  void aNegativeIncreaseAlwaysFits() {
    assertThatCode(() -> AllocationRules.requireRoom(usd("10"), usd("10"), usd("-3")))
        .doesNotThrowAnyException();
  }

  @Test
  void theTotalMustCoverWhatIsAllocated() {
    assertThatCode(() -> AllocationRules.requireTotalCoversAllocated(usd("6.4"), usd("6.4")))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> AllocationRules.requireTotalCoversAllocated(usd("5"), usd("6.4")))
        .isInstanceOfSatisfying(
            AmountBelowMinimumException.class,
            exception -> assertThat(exception.minimumUsd()).isEqualByComparingTo("6.4"));
  }
}

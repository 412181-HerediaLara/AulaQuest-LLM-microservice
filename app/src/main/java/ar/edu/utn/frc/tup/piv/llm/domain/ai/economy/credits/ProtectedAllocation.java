package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import java.math.BigDecimal;

/** Reduction floor without counting reserves twice. */
public final class ProtectedAllocation {
  private ProtectedAllocation() { }

  /** @param consumed canonical consumption, including debt already accrued
   * @param reserved all canonical reservations
   * @param purchasedFree protected acquired capacity outside reservations
   * @return absolute financial floor, which may exceed the current allocation */
  public static BigDecimal minimum(BigDecimal consumed, BigDecimal reserved, BigDecimal purchasedFree) {
    return EconomicMoney.nonNegative(EconomicMoney.nonNegative(consumed)
        .add(EconomicMoney.nonNegative(reserved)).add(EconomicMoney.nonNegative(purchasedFree)));
  }

  /** Requires matching free, unreserved lots.
   * @param allocated current absolute allocation
   * @param minimum financial floor
   * @param freeReducibleLots amount materializable from free non-purchased lots
   * @return maximum safe discretionary reduction */
  public static BigDecimal maximumReduction(BigDecimal allocated, BigDecimal minimum, BigDecimal freeReducibleLots) {
    return EconomicMoney.nonNegative(allocated).subtract(EconomicMoney.nonNegative(minimum))
        .max(BigDecimal.ZERO).min(EconomicMoney.nonNegative(freeReducibleLots));
  }
}

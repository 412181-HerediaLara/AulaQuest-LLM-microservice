package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import java.math.BigDecimal;
import java.util.Objects;

// The canonical ledger is the authority: the journal only follows the
// difference between what a fact says now and what is already attributed.
/** How a canonical financial fact moves its attribution. */
public final class CreditFactDelta {
  private CreditFactDelta() { }

  /** @param consumed canonical consumption of the fact
   * @param reserved canonical reservation of the fact */
  public static void requireCanonical(BigDecimal consumed, BigDecimal reserved) {
    if (Objects.requireNonNull(consumed, "consumed").signum() < 0
        || Objects.requireNonNull(reserved, "reserved").signum() < 0) {
      throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
  }

  /** @param canonical consumption the fact reports now
   * @param attributed consumption already attributed to lots
   * @return positive to consume, negative to restitute, zero if aligned */
  public static BigDecimal consumption(BigDecimal canonical, BigDecimal attributed) {
    return Objects.requireNonNull(canonical, "canonical")
        .subtract(Objects.requireNonNull(attributed, "attributed"));
  }

  /** @param attributed reservation already attributed to lots
   * @param canonical reservation the fact reports now
   * @return reservation to release, or zero */
  public static BigDecimal release(BigDecimal attributed, BigDecimal canonical) {
    return Objects.requireNonNull(attributed, "attributed")
        .subtract(Objects.requireNonNull(canonical, "canonical")).max(BigDecimal.ZERO);
  }

  /** @param canonical reservation the fact reports now
   * @param attributed reservation attributed after releases
   * @return reservation still to restore or reserve, or zero */
  public static BigDecimal missingReservation(BigDecimal canonical, BigDecimal attributed) {
    return Objects.requireNonNull(canonical, "canonical")
        .subtract(Objects.requireNonNull(attributed, "attributed")).max(BigDecimal.ZERO);
  }
}

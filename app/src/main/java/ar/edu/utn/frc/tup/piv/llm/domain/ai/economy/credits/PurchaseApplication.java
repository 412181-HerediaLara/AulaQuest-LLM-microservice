package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import java.math.BigDecimal;

/** @param acquiredUsd gross acquisition
 * @param priorConsumptionUsd acquired amount covering accrued consumption
 * @param priorReservationsUsd acquired amount backing existing reservations
 * @param freeUsd unconsumed, unreserved acquired capacity
 * @param allocatedUsd resulting allocation
 * @param availableUsd signed availability */
public record PurchaseApplication(BigDecimal acquiredUsd, BigDecimal priorConsumptionUsd,
    BigDecimal priorReservationsUsd, BigDecimal freeUsd, BigDecimal allocatedUsd, BigDecimal availableUsd) {

  /** Rejects inconsistent applications. */
  public PurchaseApplication {
    acquiredUsd = EconomicMoney.nonNegative(acquiredUsd);
    priorConsumptionUsd = EconomicMoney.nonNegative(priorConsumptionUsd);
    priorReservationsUsd = EconomicMoney.nonNegative(priorReservationsUsd);
    freeUsd = EconomicMoney.nonNegative(freeUsd);
    allocatedUsd = EconomicMoney.nonNegative(allocatedUsd);
    if (acquiredUsd.signum() == 0 || acquiredUsd.compareTo(priorConsumptionUsd.add(priorReservationsUsd).add(freeUsd)) != 0
        || allocatedUsd.compareTo(acquiredUsd) < 0 || availableUsd == null
        || availableUsd.compareTo(allocatedUsd) > 0) {
      throw new IllegalArgumentException("Inconsistent purchase application");
    }
    EconomicMoney.nonNegative(availableUsd.abs());
  }

  /** Calculates from a consistent snapshot.
   * @param allocated current allocation
   * @param consumed accrued canonical consumption
   * @param reserved canonical reservations
   * @param acquired newly acquired capacity
   * @return exact application, including purchases smaller than debt */
  public static PurchaseApplication apply(BigDecimal allocated, BigDecimal consumed,
      BigDecimal reserved, BigDecimal acquired) {
    BigDecimal allocation = EconomicMoney.nonNegative(allocated);
    BigDecimal consumption = EconomicMoney.nonNegative(consumed);
    BigDecimal reservations = EconomicMoney.nonNegative(reserved);
    BigDecimal debt = consumption.subtract(allocation).max(BigDecimal.ZERO);
    BigDecimal shortfall = consumption.add(reservations).subtract(allocation).max(BigDecimal.ZERO);
    return byObligations(allocation, consumption, reservations, acquired, debt, shortfall.subtract(debt));
  }


  /** Applies real uncovered obligations before creating a protected remainder. */
  public static PurchaseApplication byObligations(BigDecimal allocated, BigDecimal consumed, BigDecimal reserved,
      BigDecimal acquired, BigDecimal uncoveredConsumption, BigDecimal uncoveredReservations) {
    BigDecimal allocation = EconomicMoney.nonNegative(allocated);
    BigDecimal consumption = EconomicMoney.nonNegative(consumed);
    BigDecimal reservations = EconomicMoney.nonNegative(reserved);
    BigDecimal purchase = EconomicMoney.nonNegative(acquired);
    BigDecimal debt = EconomicMoney.nonNegative(uncoveredConsumption);
    BigDecimal held = EconomicMoney.nonNegative(uncoveredReservations);
    if (debt.compareTo(consumption) > 0 || held.compareTo(reservations) > 0) {
      throw new IllegalArgumentException("Uncovered obligations exceed canonical amounts");
    }
    BigDecimal consumptionCoverage = purchase.min(debt);
    BigDecimal reservationCoverage = purchase.subtract(consumptionCoverage).min(held);
    BigDecimal free = purchase.subtract(consumptionCoverage).subtract(reservationCoverage);
    return new PurchaseApplication(purchase, consumptionCoverage, reservationCoverage, free,
        allocation.add(purchase), allocation.add(purchase).subtract(consumption).subtract(reservations));
  }

  /** @return acquired rights not yet consumed; the reserved part is not freely usable */
  public BigDecimal protectedRemainingUsd() {
    return priorReservationsUsd.add(freeUsd);
  }

  /** @return replaced course excess, not new funding */
  public BigDecimal replacedCommitmentUsd() {
    return priorConsumptionUsd.add(priorReservationsUsd);
  }
}
